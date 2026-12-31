package com.moion.gathering.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.inOrder;

import com.moion.gathering.repository.CartRepository;
import com.moion.gathering.support.EditingRaceTestSupport;
import com.moion.member.support.BrowserSession;
import com.moion.member.support.BrowserSession.Result;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;

// 동반인 등록이 다른 편집, 초대 참여, 금액 확인과 겹칠 때. 1건당 최대 방문 인원은 8명이다
class CompanionConcurrencyTest extends EditingRaceTestSupport {

    @MockitoSpyBean
    private CartRepository cartRepository;

    @Test
    @DisplayName("두 사람이 같은 화면에서 동시에 등록하면 200과 409이고 먼저 저장한 사람의 동반인만 남는다")
    void savesOnlyOneMember() throws Exception {
        Prepared ready = prepare("bring-both");
        meetAtGatheringLock();

        List<Result> results = together(() -> bring(ready.host(), ready.gathering(), 3, 1, 0),
                () -> bring(ready.guest(), ready.gathering(), 3, 1));

        assertThat(statuses(results)).containsExactly(200, 409);
        boolean hostWon = results.get(0).status() == 200;
        assertThat(results.get(hostWon ? 1 : 0).code()).isEqualTo("DRAFT_REVISION_MISMATCH");
        assertThat(companions(ready.gathering(), ready.host())).hasSize(hostWon ? 2 : 0);
        assertThat(companions(ready.gathering(), ready.guest())).hasSize(hostWon ? 0 : 1);
        assertThat(revision(ready.gathering())).isEqualTo(4);
    }

    @Test
    @DisplayName("같은 사람이 두 기기에서 똑같은 구성을 동시에 보내도 200과 409이고 한 번만 저장된다")
    void savesOnceForSameMember() throws Exception {
        Prepared ready = prepare("bring-twice");
        BrowserSession tablet = secondBrowser(ready.guest());
        at(DAY.atTime(16, 0));
        meetAtGatheringLock();

        List<Result> results = together(() -> bring(ready.guest(), ready.gathering(), 3, 1, 1),
                () -> bring(tablet, ready.gathering(), 3, 1, 1));

        assertThat(statuses(results)).containsExactly(200, 409);
        assertThat(companions(ready.gathering())).hasSize(2);
        assertThat(revision(ready.gathering())).isEqualTo(4);
    }

    @Test
    @DisplayName("동반인 등록이 메뉴 변경이나 삭제와 겹치면 200과 409이고, 저장된 메뉴와 명단으로 계산한 금액이 화면과 같다")
    void savesOnlyOneOfCompanionAndCart() throws Exception {
        Prepared ready = prepare("bring-cart");
        long gathering = ready.gathering();
        meetAtGatheringLock();

        List<Result> changed = together(() -> bring(ready.guest(), gathering, 3, 1),
                () -> put(ready.host(), gathering, ready.meat(), 6, 3));
        assertThat(statuses(changed)).containsExactly(200, 409);
        boolean companionWon = changed.get(0).status() == 200;
        assertGuestAmount(ready, companionWon ? 60_000 : 120_000, companionWon ? 40_000 : 60_000);

        List<Result> removed = together(() -> bring(ready.guest(), gathering, 4, 1, 1),
                () -> remove(ready.host(), gathering, ready.meat(), 4));
        assertThat(statuses(removed)).containsExactly(200, 409);
        if (removed.get(1).status() == 200) {
            assertGuestAmount(ready, 0, 0);
        } else {
            long total = companionWon ? 60_000 : 120_000;
            assertGuestAmount(ready, total, total / 4 * 3);
        }
        assertThat(revision(gathering)).isEqualTo(5);
    }

    @Test
    @DisplayName("마지막 한 자리에 동반인 등록이 먼저 저장되면 초대 참여는 422, 참여가 먼저면 등록은 409다. 어느 쪽이든 8명이다")
    void fillsLastSeatOnlyOnce() throws Exception {
        User late = user("bring-seat-late");
        Prepared companionFirst = prepare("bring-seat-a");
        bring(companionFirst.host(), companionFirst.gathering(), 3, 1, 1, 1, 1, 1);
        List<Result> joinLater = secondGoesFirst(() -> join(late, companionFirst.token()),
                () -> bring(companionFirst.guest(), companionFirst.gathering(), 4, 1));
        assertError(joinLater.get(0), 422, "PARTY_SIZE_OUT_OF_RANGE");
        assertThat(joinLater.get(1).status()).isEqualTo(200);
        assertVisitors(companionFirst, 8);

        slot = slots.slot(configuredStoreId, DAY.atTime(20, 0), 20, 0);
        Prepared joinFirst = prepare("bring-seat-b");
        bring(joinFirst.host(), joinFirst.gathering(), 3, 1, 1, 1, 1, 1);
        List<Result> companionLater = secondGoesFirst(() -> bring(joinFirst.guest(), joinFirst.gathering(), 4, 1),
                () -> join(late, joinFirst.token()));
        assertError(companionLater.get(0), 409, "DRAFT_REVISION_MISMATCH");
        assertThat(companionLater.get(1).status()).isEqualTo(201);
        assertVisitors(joinFirst, 8);
    }

    @Test
    @DisplayName("금액 확인이 먼저 저장되면 기록은 남고 등록 뒤 미확인이 된다. 등록이 먼저면 옛 화면의 확인은 409다")
    void ordersConfirmationAndCompanion() throws Exception {
        Prepared confirmFirst = prepare("bring-confirm-a");
        List<Result> later = secondGoesFirst(() -> bring(confirmFirst.host(), confirmFirst.gathering(), 3, 1),
                () -> confirmAmount(confirmFirst.guest(), confirmFirst.gathering(), 3, 30_000, false));
        assertThat(later).extracting(Result::status).containsExactly(200, 201);
        assertThat(confirmations(confirmFirst.gathering())).hasSize(1);
        assertThat(confirmed(confirmFirst.guest(), confirmFirst.gathering())).isFalse();

        slot = slots.slot(configuredStoreId, DAY.atTime(20, 0), 20, 0);
        Prepared companionFirst = prepare("bring-confirm-b");
        List<Result> rejected = secondGoesFirst(
                () -> confirmAmount(companionFirst.guest(), companionFirst.gathering(), 3, 30_000, false),
                () -> bring(companionFirst.host(), companionFirst.gathering(), 3, 1));
        assertError(rejected.get(0), 409, "DRAFT_REVISION_MISMATCH");
        assertThat(rejected.get(1).status()).isEqualTo(200);
        assertThat(confirmations(companionFirst.gathering())).isEmpty();
    }

    @Test
    @DisplayName("모임 잠금을 기다리는 사이 나간 사람의 등록은 404이고 동반인이 남지 않는다")
    void rechecksParticipationAfterWaiting() throws Exception {
        Prepared ready = prepare("bring-wait");

        List<Result> results = secondGoesFirst(() -> bring(ready.guest(), ready.gathering(), 3, 1), () -> {
            rows.leave(ready.gathering(), ready.guest().id(), "LEFT");
            return finalCheck(ready.host(), ready.gathering());
        });

        assertError(results.get(0), 404, "GATHERING_NOT_FOUND");
        assertThat(results.get(1).status()).isEqualTo(200);
        assertThat(companions(ready.gathering())).isEmpty();
        assertThat(revision(ready.gathering())).isEqualTo(3);
    }

    @Test
    @DisplayName("동반인 등록과 초대 참여 모두 모임을 잠그고 담긴 메뉴의 단가를 잡아 둔 다음에 합계를 계산한다")
    void locksPriceBeforeCalculating() {
        Prepared ready = prepare("bring-price");
        User late = user("bring-price-late");
        at(DAY.atTime(16, 0));

        clearInvocations(gatheringRepository, cartRepository);
        assertThat(bring(ready.guest(), ready.gathering(), 3, 1).status()).isEqualTo(200);
        assertPriceLocked(ready);

        clearInvocations(gatheringRepository, cartRepository);
        assertThat(join(late, ready.token()).status()).isEqualTo(201);
        assertPriceLocked(ready);
    }

    // 두 사람이 고기 3개, 60,000원을 담았다. 버전은 3이다
    private Prepared prepare(String prefix) {
        User host = user(prefix + "-host");
        User guest = user(prefix + "-guest");
        Invite invite = create(host, slot);
        assertThat(join(guest, invite.token()).status()).isEqualTo(201);
        long meat = meat(20_000);
        assertThat(put(host, invite.gatheringId(), meat, 3, 2).status()).isEqualTo(200);
        return new Prepared(host, guest, invite.gatheringId(), invite.token(), meat);
    }

    private void assertGuestAmount(Prepared ready, long total, long amount) {
        JsonNode data = finalCheckData(ready.guest(), ready.gathering());
        assertThat(data.path("totalAmount").asLong()).isEqualTo(total);
        assertThat(data.path("myAmount").asLong()).isEqualTo(amount);
    }

    private void assertVisitors(Prepared ready, int count) {
        assertThat(finalCheckData(ready.host(), ready.gathering()).path("visitorCount").asInt()).isEqualTo(count);
    }

    private void assertPriceLocked(Prepared ready) {
        InOrder order = inOrder(gatheringRepository, cartRepository);
        order.verify(gatheringRepository).lockById(anyLong());
        order.verify(cartRepository).lockMenus(Set.of(ready.meat()));
        order.verify(cartRepository).currentTotal(ready.gathering(), configuredStoreId);
    }

    private record Prepared(User host, User guest, long gathering, String token, long meat) {
    }
}
