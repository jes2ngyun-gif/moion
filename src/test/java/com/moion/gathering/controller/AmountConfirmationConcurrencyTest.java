package com.moion.gathering.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;

import com.moion.gathering.repository.CartRepository;
import com.moion.gathering.repository.ConfirmationRepository;
import com.moion.gathering.support.EditingRaceTestSupport;
import com.moion.member.support.BrowserSession;
import com.moion.member.support.BrowserSession.Result;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

class AmountConfirmationConcurrencyTest extends EditingRaceTestSupport {

    @MockitoSpyBean
    private ConfirmationRepository confirmationRepository;

    @MockitoSpyBean
    private CartRepository cartRepository;

    @Test
    @DisplayName("같은 회원이 두 브라우저에서 동시에 확인하면 201과 200이고, 확인과 동의가 한 건씩 같은 번호로 남는다")
    void savesOnceForSameMember() throws Exception {
        Prepared ready = prepare("confirm-same");
        BrowserSession other = secondBrowser(ready.guest());
        meetAtGatheringLock();

        List<Result> results = together(
                () -> confirmAmount(ready.guest(), ready.gathering(), 3, 20_000, true),
                () -> confirmAmount(other, ready.gathering(), 3, 20_000, true));

        assertThat(statuses(results)).containsExactly(200, 201);
        assertThat(results.get(0).body().path("data")).isEqualTo(results.get(1).body().path("data"));
        assertThat(confirmations(ready.gathering())).hasSize(1);
        assertThat(consents(ready.gathering())).hasSize(1);
    }

    @Test
    @DisplayName("서로 다른 회원이 같은 버전을 동시에 확인하면 둘 다 201이다. 확인은 버전을 올리지 않는다")
    void savesBothMembers() throws Exception {
        Prepared ready = prepare("confirm-both");
        meetAtGatheringLock();

        List<Result> results = together(
                () -> confirmAmount(ready.host(), ready.gathering(), 3, 20_000, true),
                () -> confirmAmount(ready.guest(), ready.gathering(), 3, 20_000, true));

        assertThat(statuses(results)).containsExactly(201, 201);
        assertThat(confirmations(ready.gathering())).hasSize(2);
        assertThat(revision(ready.gathering())).isEqualTo(3);
    }

    @Test
    @DisplayName("확인이 먼저 저장되고 메뉴가 바뀌면 둘 다 성공한다. 기록은 남지만 화면은 미확인으로 돌아간다")
    void invalidatesConfirmationByLaterEdit() throws Exception {
        Prepared ready = prepare("confirm-first");

        List<Result> results = secondGoesFirst(
                () -> put(ready.host(), ready.gathering(), ready.meat(), 3, 3),
                () -> confirmAmount(ready.guest(), ready.gathering(), 3, 20_000, true));

        assertThat(results).extracting(Result::status).containsExactly(200, 201);
        assertThat(confirmations(ready.gathering())).singleElement().satisfies(row -> assertThat(row)
                .containsEntry("draft_revision", 3).containsEntry("amount", 20_000L));
        assertThat(confirmed(ready.guest(), ready.gathering())).isFalse();
    }

    @Test
    @DisplayName("메뉴 변경이 먼저 저장되면 기다리던 옛 화면의 확인은 409이고 기록이 없다")
    void rejectsConfirmationAfterEdit() throws Exception {
        Prepared ready = prepare("confirm-late");

        List<Result> results = secondGoesFirst(
                () -> confirmAmount(ready.guest(), ready.gathering(), 3, 20_000, true),
                () -> put(ready.host(), ready.gathering(), ready.meat(), 3, 3));

        assertError(results.get(0), 409, "DRAFT_REVISION_MISMATCH");
        assertThat(results.get(1).status()).isEqualTo(200);
        assertThat(confirmations(ready.gathering())).isEmpty();
        assertThat(consents(ready.gathering())).isEmpty();
    }

    @Test
    @DisplayName("금액 확인을 저장한 뒤 동의 저장이 실패하면 둘 다 남지 않는다. 다시 보내면 201, 한 번 더 보내면 200이다")
    void rollsBackConfirmationWhenConsentFails() {
        Prepared ready = prepare("confirm-fail");
        String before = fullState(ready.gathering());

        doThrow(new IllegalStateException("동의 저장 실패")).when(confirmationRepository)
                .insertConsent(anyLong(), anyLong(), anyInt(), any(), any());
        assertError(confirmAmount(ready.guest(), ready.gathering(), 3, 20_000, true), 500, "INTERNAL_ERROR");
        InOrder order = inOrder(confirmationRepository);
        order.verify(confirmationRepository).insertConfirmation(anyLong(), anyLong(), any(), any());
        order.verify(confirmationRepository).insertConsent(anyLong(), anyLong(), anyInt(), any(), any());
        assertThat(fullState(ready.gathering())).isEqualTo(before);

        // 장애가 풀리면 같은 요청으로 저장된다
        doCallRealMethod().when(confirmationRepository)
                .insertConsent(anyLong(), anyLong(), anyInt(), any(), any());
        assertThat(confirmAmount(ready.guest(), ready.gathering(), 3, 20_000, true).status()).isEqualTo(201);
        assertThat(confirmAmount(ready.guest(), ready.gathering(), 3, 20_000, true).status()).isEqualTo(200);
        assertThat(consents(ready.gathering())).hasSize(1);
    }

    @Test
    @DisplayName("모임을 잠그고 담긴 메뉴의 단가를 잡아 둔 다음에 합계를 계산한다")
    void locksPriceBeforeCalculating() {
        Prepared ready = prepare("confirm-price");
        clearInvocations(gatheringRepository, cartRepository);

        assertThat(confirmAmount(ready.guest(), ready.gathering(), 3, 20_000, true).status()).isEqualTo(201);

        InOrder order = inOrder(gatheringRepository, cartRepository);
        order.verify(gatheringRepository).lockById(ready.gathering());
        order.verify(cartRepository).lockMenus(Set.of(ready.meat()));
        order.verify(cartRepository).currentTotal(ready.gathering(), configuredStoreId);
    }

    // 40,000원을 두 사람이 20,000원씩. 예약자의 동반인 1명이 분담에서 빠져 두 사람 모두 동의가 필요하다. 버전은 3이다
    private Prepared prepare(String prefix) {
        User host = user(prefix + "-host");
        User guest = user(prefix + "-guest");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(guest, invite.token());
        rows.companion((long) participation(gathering, host.id()).get("id"), 0);
        long meat = meat(20_000);
        assertThat(put(host, gathering, meat, 2, 2).status()).isEqualTo(200);
        return new Prepared(host, guest, gathering, meat);
    }

    private record Prepared(User host, User guest, long gathering, long meat) {
    }
}
