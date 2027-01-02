package com.moion.gathering.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moion.gathering.repository.GatheringRepository.LockedGathering;
import com.moion.gathering.repository.OrderSheetRepository.SheetTotals;
import com.moion.gathering.support.CartItemTestSupport;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

// 접수할 때 쓰는 저장 SQL. 트랜잭션은 테스트가 직접 열어 커밋과 롤백 뒤의 행을 본다
// 저장소가 던진 IllegalStateException은 Spring이 InvalidDataAccessApiUsageException으로 감싸서 내보낸다
class OrderSheetRepositoryTest extends CartItemTestSupport {

    private static final LocalDateTime NOW = DAY.atTime(16, 0, 0, 123_456_000);

    @Autowired
    private OrderSheetRepository orderSheets;

    @Autowired
    private StoreRequestRepository requests;

    @Autowired
    private StoreRequestNoticeRepository notices;

    @Autowired
    private GatheringRepository gatheringRows;

    @Autowired
    private InviteLinkRepository inviteLinks;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    @DisplayName("주문서부터 알림까지 저장하고 커밋한다. 편집은 잠기고 주문서 번호만 1 오르며 링크가 닫힌다")
    void savesEverything() {
        Prepared ready = prepare("sheet-all");
        long request = inTransaction(() -> save(ready, 20_000));

        Map<String, Object> sheet = jdbcTemplate.queryForMap("SELECT * FROM order_sheet WHERE gathering_id = ?",
                ready.gathering());
        assertThat(sheet).containsEntry("version", 1).containsEntry("status", "VALID")
                .containsEntry("total_amount", 20_000L).containsEntry("confirmed_at", NOW)
                .containsEntry("voided_at", null).containsEntry("void_reason", null);
        assertThat(jdbcTemplate.queryForMap("SELECT * FROM store_request WHERE id = ?", request))
                .containsEntry("result", "PENDING").containsEntry("requested_at", NOW)
                .containsEntry("response_deadline", NOW.plusMinutes(60)).containsEntry("responded_by", null);
        assertThat(gatherings.gathering(ready.gathering())).containsEntry("status", "EDIT_LOCKED")
                .containsEntry("draft_revision", 2).containsEntry("next_version", 2);
        assertThat(gatherings.link(ready.gathering())).containsEntry("status", "CLOSED_BY_CONFIRM")
                .containsEntry("ended_at", NOW);
        assertThat(jdbcTemplate.queryForMap("SELECT * FROM store_inbox WHERE source_id = ?", request))
                .containsEntry("store_id", configuredStoreId).containsEntry("source_type", "STORE_REQUEST")
                .containsEntry("item_type", "STORE_REQUEST_CREATED").containsEntry("status", "OPEN")
                .containsEntry("handled_by", null).containsEntry("handled_at", null);
    }

    @Test
    @DisplayName("결제자 금액의 합이 총액보다 1원 모자라면 멈추고, 앞서 저장한 주문서도 남지 않는다")
    void rollsBackWhenTotalsDiffer() {
        Prepared ready = prepare("sheet-total");
        String before = fullState(ready.gathering());

        assertThatThrownBy(() -> inTransaction(() -> save(ready, 19_999)))
                .isInstanceOf(InvalidDataAccessApiUsageException.class).hasMessageContaining("합이 맞지 않습니다");

        assertThat(fullState(ready.gathering())).isEqualTo(before);
        assertThat(jdbcTemplate.queryForList("SELECT * FROM order_sheet WHERE gathering_id = ?", ready.gathering()))
                .isEmpty();
    }

    @Test
    @DisplayName("저장한 건수나 인원이 계산과 다르거나 예약자 표시가 없으면 멈춘다")
    void checksCountsAndHost() {
        Prepared ready = prepare("sheet-count");
        assertThatThrownBy(() -> inTransaction(() -> {
            long sheet = sheet(ready);
            orderSheets.insertItem(sheet, ready.menu(), "고기", 20_000, 1, 20_000);
            orderSheets.insertPayer(sheet, ready.host().id(), 1, 20_000, true, ready.confirmation(), null);
            orderSheets.verifyTotals(sheet, ready.gathering(), new SheetTotals(20_000, 1, 1, 2, 1));
            return sheet;
        })).hasMessageContaining("계산과 다릅니다");
        assertThatThrownBy(() -> inTransaction(() -> {
            long sheet = sheet(ready);
            orderSheets.insertItem(sheet, ready.menu(), "고기", 20_000, 1, 20_000);
            orderSheets.insertPayer(sheet, ready.host().id(), 1, 20_000, false, ready.confirmation(), null);
            orderSheets.verifyTotals(sheet, ready.gathering(), new SheetTotals(20_000, 1, 1, 1, 1));
            return sheet;
        })).hasMessageContaining("합이 맞지 않습니다");
    }

    @Test
    @DisplayName("이미 닫히거나 폐기된 링크는 종료 시각까지 그대로 두고, 상태와 종료 시각이 어긋난 링크면 멈춘다")
    void keepsEndedLink() {
        Prepared ready = prepare("sheet-link");
        long gathering = ready.gathering();
        for (String ended : List.of("REVOKED", "CLOSED_BY_CONFIRM")) {
            jdbcTemplate.update("UPDATE invite_link SET status = ?, ended_at = ? WHERE gathering_id = ?",
                    ended, NOW.minusDays(1), gathering);
            Map<String, Object> before = gatherings.link(gathering);
            inviteLinks.closeForConfirmation(gathering, NOW);
            assertThat(gatherings.link(gathering)).isEqualTo(before);
        }

        jdbcTemplate.update("UPDATE invite_link SET status = 'REISSUED' WHERE gathering_id = ?", gathering);
        assertLinkStops(gathering);
        jdbcTemplate.update("UPDATE invite_link SET status = 'VALID' WHERE gathering_id = ?", gathering);
        assertLinkStops(gathering);
        // 최신 링크는 폐기됐는데 그 전 링크가 유효한 채로 남은 경우
        jdbcTemplate.update("UPDATE invite_link SET ended_at = NULL WHERE gathering_id = ?", gathering);
        jdbcTemplate.update("""
                INSERT INTO invite_link (gathering_id, version, token, status, issued_at, ended_at)
                VALUES (?, 2, 'sheet-link-token', 'REVOKED', ?, ?)
                """, gathering, NOW, NOW);
        assertLinkStops(gathering);
        jdbcTemplate.update("DELETE FROM invite_link WHERE gathering_id = ?", gathering);
        assertLinkStops(gathering);
    }

    @Test
    @DisplayName("잠글 때 읽은 버전이나 주문서 번호가 달라졌으면 편집을 잠그지 않는다. 번호가 int 최댓값이면 더 올리지 않는다")
    void locksOnlyUnchangedGathering() {
        Prepared ready = prepare("sheet-lock");
        long gathering = ready.gathering();
        assertThatThrownBy(() -> gatheringRows.lockEditingForRequest(row(ready, 3, 1)))
                .isInstanceOf(InvalidDataAccessApiUsageException.class);
        assertThatThrownBy(() -> gatheringRows.lockEditingForRequest(row(ready, 2, 2)))
                .isInstanceOf(InvalidDataAccessApiUsageException.class);
        assertThatThrownBy(() -> gatheringRows.lockEditingForRequest(row(ready, 2, Integer.MAX_VALUE)))
                .isInstanceOf(ArithmeticException.class);
        assertThat(gatherings.gathering(gathering)).containsEntry("status", "EDITING");
    }

    @Test
    @DisplayName("확인 요청 사건은 같은 키로 다시 찾고, 받은 사람을 기억한다. 같은 사건을 또 저장하거나 두 번 알리면 실패한다")
    void remembersReminder() {
        Prepared ready = prepare("sheet-remind");
        long gathering = ready.gathering();
        String key = "CONFIRM_REQUESTED:" + gathering + ":2";
        assertThat(notices.findReminder(key, "CONFIRM_REQUESTED", gathering)).isEmpty();

        long event = notices.insertEvent("CONFIRM_REQUESTED", key, gathering, null, NOW);
        assertThat(notices.findReminder(key, "CONFIRM_REQUESTED", gathering)).contains(event);
        assertThat(notices.findNotifiedMemberIds(event, "CONFIRM_REQUESTED")).isEmpty();
        notices.insertNotification(event, "CONFIRM_REQUESTED", ready.host().id(), "안내", null, NOW);
        assertThat(notices.findNotifiedMemberIds(event, "CONFIRM_REQUESTED")).containsExactly(ready.host().id());

        assertThatThrownBy(() -> notices.insertEvent("CONFIRM_REQUESTED", key, gathering, null, NOW))
                .isInstanceOf(DuplicateKeyException.class);
        assertThatThrownBy(() -> notices.insertNotification(event, "CONFIRM_REQUESTED", ready.host().id(), "안내",
                null, NOW)).isInstanceOf(DuplicateKeyException.class);
        assertThatThrownBy(() -> notices.findReminder(key, "CONFIRM_REQUESTED", gathering + 1))
                .isInstanceOf(InvalidDataAccessApiUsageException.class);
    }

    private void assertLinkStops(long gathering) {
        assertThatThrownBy(() -> inviteLinks.closeForConfirmation(gathering, NOW))
                .isInstanceOf(InvalidDataAccessApiUsageException.class);
    }

    private long save(Prepared ready, long payerAmount) {
        long gathering = ready.gathering();
        long sheet = sheet(ready);
        orderSheets.insertItem(sheet, ready.menu(), "고기", 20_000, 1, 20_000);
        orderSheets.insertPayer(sheet, ready.host().id(), 1, payerAmount, true, ready.confirmation(), null);
        orderSheets.verifyTotals(sheet, gathering, new SheetTotals(20_000, 1, 1, 1, 1));
        long request = requests.insertPending(sheet, NOW, NOW.plusMinutes(60));
        gatheringRows.lockEditingForRequest(row(ready, 2, 1));
        inviteLinks.closeForConfirmation(gathering, NOW);
        long event = notices.insertEvent("STORE_REQUEST_CREATED", "STORE_REQUEST_CREATED:" + gathering + ":2",
                gathering, request, NOW);
        notices.insertInbox(configuredStoreId, request, NOW);
        notices.insertNotification(event, "STORE_REQUEST_CREATED", ready.host().id(), "안내", NOW.plusMinutes(60),
                NOW);
        return request;
    }

    private long sheet(Prepared ready) {
        return orderSheets.insertSheet(ready.gathering(), 1, slot, 1, 1, 20_000, NOW);
    }

    private LockedGathering row(Prepared ready, int draftRevision, int nextVersion) {
        return new LockedGathering(ready.gathering(), ready.host().id(), slot, "EDITING", draftRevision, nextVersion,
                null);
    }

    private long inTransaction(Supplier<Long> work) {
        return new TransactionTemplate(transactionManager).execute(status -> work.get());
    }

    // 예약자 혼자 20,000원을 담고 확인까지 마친 모임. 버전은 2다
    private Prepared prepare(String prefix) {
        User host = user(prefix);
        long gathering = create(host, slot).gatheringId();
        long menu = meat(20_000);
        put(host, gathering, menu, 1, 1);
        return new Prepared(host, gathering, menu, confirmationId(confirmAmount(host, gathering, 2, 20_000, false)));
    }

    private record Prepared(User host, long gathering, long menu, long confirmation) {
    }
}
