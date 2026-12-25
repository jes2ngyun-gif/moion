package com.moion.gathering.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.moion.member.support.BrowserSession;
import com.moion.member.support.BrowserSession.Result;
import com.moion.member.support.SignupApiTestSupport;
import com.moion.member.support.StubIdentityProvider;
import com.moion.timeslot.support.TimeSlotFixture;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Value;
import tools.jackson.databind.JsonNode;

// 초대 참여 테스트 공통. 모임과 초대 토큰은 실제 생성 API로 만들고, 참여도 실제 API로 보낸다
// 아직 API가 없는 나가기·내보내기·차단·링크 폐기·동반인·장바구니·확정은 SQL로 준비한다
public abstract class InviteJoinTestSupport extends SignupApiTestSupport {

    protected static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    protected static final LocalDate DAY = LocalDate.of(2026, 12, 20);

    @Value("${moion.store.id}")
    protected long configuredStoreId;

    protected TimeSlotFixture slots;
    protected GatheringFixture gatherings;
    protected GatheringDetailFixture rows;
    protected long slot;

    @BeforeEach
    void prepareRows() {
        slots = new TimeSlotFixture(jdbcTemplate, configuredStoreId);
        gatherings = new GatheringFixture(jdbcTemplate);
        rows = new GatheringDetailFixture(jdbcTemplate);
        slot = slots.slot(slots.targetStore(), DAY.atTime(19, 0), 20, 14);
    }

    // 동반인·장바구니·차단 -> 모임 -> 회차·매장 순서로 지운다. 회원은 상위 클래스가 마지막에 지운다
    @AfterEach
    void removeRows() {
        rows.cleanUp();
        gatherings.cleanUp();
        slots.cleanUp();
    }

    // 가입 인증과 로그인은 기본 시각(START)에서 끝낸다
    protected User user(String localPart) {
        BrowserSession browser = newSession();
        String address = email(localPart);
        clock.set(START);
        stub.willReturn(StubIdentityProvider.identity("DI-" + address, "회원"));
        Result signup = browser.signup(address, PASSWORD, browser.startVerification());
        assertThat(signup.status()).isEqualTo(201);
        return new User(signup.body().path("data").path("memberId").asLong(), loggedIn(browser, address), address);
    }

    // 같은 계정으로 다른 브라우저에서 한 번 더 로그인한다
    protected BrowserSession secondBrowser(User user) {
        clock.set(START);
        return loggedIn(newSession(), user.address());
    }

    // 회차 당일 16:00에 실제 API로 모임을 만들고 공유 주소에서 토큰을 꺼낸다
    protected Invite create(User host, long slotId) {
        at(DAY.atTime(16, 0));
        Result result = host.browser().postWithToken("/api/gatherings", "{\"timeSlotId\":" + slotId + "}",
                host.browser().csrfToken());
        assertThat(result.status()).isEqualTo(201);
        JsonNode data = result.body().path("data");
        String url = data.path("inviteLink").path("url").asString();
        return new Invite(rows.track(data.path("gatheringId").asLong()), url.substring(url.lastIndexOf('/') + 1));
    }

    protected Result join(User user, String token) {
        return join(user.browser(), token);
    }

    protected Result join(BrowserSession browser, String token) {
        return browser.postWithToken(path(token), null, browser.csrfToken());
    }

    protected static String path(String token) {
        return "/api/invites/" + token + "/participants";
    }

    protected void at(LocalDateTime seoulTime) {
        clock.set(seoulTime.atZone(SEOUL).toInstant());
    }

    protected int revision(long gatheringId) {
        return (int) gatherings.gathering(gatheringId).get("draft_revision");
    }

    protected Map<String, Object> participation(long gatheringId, long memberId) {
        return jdbcTemplate.queryForMap("SELECT * FROM participant WHERE gathering_id = ? AND member_id = ?",
                gatheringId, memberId);
    }

    protected int reconfirmFrom(long gatheringId, long memberId) {
        return (int) participation(gatheringId, memberId).get("reconfirm_from_revision");
    }

    // 거부된 요청의 앞뒤가 같아야 하는 값: 모임, 참여자 전원, 링크, 좌석·주문서·알림
    protected String state(long gatheringId) {
        return gatherings.gathering(gatheringId)
                + "|" + jdbcTemplate.queryForList("SELECT * FROM participant WHERE gathering_id = ? ORDER BY id",
                gatheringId)
                + "|" + jdbcTemplate.queryForList("SELECT * FROM invite_link WHERE gathering_id = ? ORDER BY id",
                gatheringId)
                + "|" + gatherings.untouchedCounts();
    }

    protected static void assertError(Result result, int status, String code) {
        assertThat(result.status()).isEqualTo(status);
        assertThat(result.code()).isEqualTo(code);
        assertThat(result.body().path("errors").isEmpty()).isTrue();
        assertThat(result.body().has("data")).isFalse();
    }

    private static BrowserSession loggedIn(BrowserSession browser, String address) {
        assertThat(browser.login(address, PASSWORD).status()).isEqualTo(200);
        browser.fetchCsrf();
        return browser;
    }

    public record User(long id, BrowserSession browser, String address) {
    }

    public record Invite(long gatheringId, String token) {
    }
}
