package com.moion.gathering.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.times;

import com.moion.gathering.repository.InviteLinkRepository;
import com.moion.gathering.repository.OrderSheetRepository;
import com.moion.gathering.repository.StoreRequestNoticeRepository;
import com.moion.gathering.repository.StoreRequestRepository;
import com.moion.gathering.support.StoreRequestTestSupport;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

// 저장 도중 하나가 실패하면 이번 요청이 쓴 것이 모두 사라지는지 본다. 실패시킨 호출 말고는 실제로 저장한다
class StoreRequestRollbackTest extends StoreRequestTestSupport {

    @MockitoSpyBean
    private StoreRequestNoticeRepository noticeRepository;

    @MockitoSpyBean
    private StoreRequestRepository requestRepository;

    @MockitoSpyBean
    private OrderSheetRepository orderSheetRepository;

    @MockitoSpyBean
    private InviteLinkRepository inviteLinkRepository;

    @Test
    @DisplayName("여섯 번째 알림 저장이 실패하면 주문서부터 알림까지 모두 남지 않는다. 다시 보내면 201, 한 번 더 보내면 200이다")
    void rollsBackEverythingWhenLastNotificationFails() {
        Party party = confirmedSix("rollback-last");
        String before = requestState(party.id());
        failNotificationAt(6);

        assertError(request(party.host(), party.id(), 7), 500, "INTERNAL_ERROR");

        InOrder order = inOrder(requestRepository, noticeRepository);
        order.verify(requestRepository).insertPending(anyLong(), any(), any());
        order.verify(noticeRepository).insertInbox(anyLong(), anyLong(), any());
        order.verify(noticeRepository, times(6)).insertNotification(anyLong(), anyString(), anyLong(), anyString(),
                any(), any());
        assertThat(requestState(party.id())).isEqualTo(before);
        assertNothingIssued(party.id());

        recoverNotification();
        assertThat(request(party.host(), party.id(), 7).status()).isEqualTo(201);
        assertThat(request(party.host(), party.id(), 7).status()).isEqualTo(200);
        assertIssuedOnce(party);
    }

    @Test
    @DisplayName("접수가 실패해도 앞서 커밋한 확인 요청 안내는 읽은 표시까지 그대로 남는다")
    void keepsEarlierReminder() {
        Party party = party("rollback-reminder", 3, 3);
        confirmMine(party.host(), party.id());
        assertError(request(party.host(), party.id(), 4), 409, "CONFIRMATION_INCOMPLETE");
        jdbcTemplate.update("UPDATE notification SET read_at = ? WHERE recipient_member_id = ?",
                DAY.atTime(16, 1), party.guest(1).id());
        confirmAll(party);
        String before = requestState(party.id());
        failNotificationAt(3);

        assertError(request(party.host(), party.id(), 4), 500, "INTERNAL_ERROR");
        assertThat(requestState(party.id())).isEqualTo(before);

        recoverNotification();
        assertThat(request(party.host(), party.id(), 4).status()).isEqualTo(201);
        assertIssuedOnce(party);
        assertThat(recipients(party.id(), REMINDED)).hasSize(2);
    }

    @Test
    @DisplayName("미확인 안내의 두 번째 알림이 실패하면 409가 아니라 500이고 첫 번째 알림도 남지 않는다. 다시 보내면 두 명 모두 받는다")
    void rollsBackReminderTogether() {
        Party party = party("rollback-missing", 3, 3);
        confirmMine(party.host(), party.id());
        String before = requestState(party.id());
        failNotificationAt(2);

        assertError(request(party.host(), party.id(), 4), 500, "INTERNAL_ERROR");
        assertThat(requestState(party.id())).isEqualTo(before);

        recoverNotification();
        assertError(request(party.host(), party.id(), 4), 409, "CONFIRMATION_INCOMPLETE");
        assertThat(recipients(party.id(), REMINDED))
                .containsExactlyInAnyOrderElementsOf(party.memberIds().subList(1, 3));
    }

    @Test
    @DisplayName("업무함 저장이나 링크 닫기가 실패해도 모두 되돌리고, 복구되면 한 번만 접수한다")
    void rollsBackWhenInboxOrLinkFails() {
        Party party = party("rollback-inbox", 2, 2);
        confirmAll(party);
        String before = requestState(party.id());

        doThrow(new IllegalStateException("업무함 저장 실패")).when(noticeRepository)
                .insertInbox(anyLong(), anyLong(), any());
        assertError(request(party.host(), party.id(), 3), 500, "INTERNAL_ERROR");
        assertThat(requestState(party.id())).isEqualTo(before);
        doCallRealMethod().when(noticeRepository).insertInbox(anyLong(), anyLong(), any());

        doThrow(new IllegalStateException("링크 닫기 실패")).when(inviteLinkRepository)
                .closeForConfirmation(anyLong(), any());
        assertError(request(party.host(), party.id(), 3), 500, "INTERNAL_ERROR");
        assertThat(requestState(party.id())).isEqualTo(before);
        doCallRealMethod().when(inviteLinkRepository).closeForConfirmation(anyLong(), any());

        assertThat(request(party.host(), party.id(), 3).status()).isEqualTo(201);
        assertIssuedOnce(party);
    }

    @Test
    @DisplayName("저장한 결제자 금액이 1원이라도 달라지면 합계를 다시 더할 때 걸려 500이고 주문서가 남지 않는다")
    void rollsBackWhenSavedAmountDiffers() {
        Party party = party("rollback-amount", 2, 2);
        confirmAll(party);
        String before = requestState(party.id());
        doAnswer(call -> {
            Object result = call.callRealMethod();
            // 같은 스레드라 접수 중인 트랜잭션 안에서 바뀐다
            jdbcTemplate.update("UPDATE payer_share SET amount = amount - 1 WHERE order_sheet_id = ? AND member_id = ?",
                    (Long) call.getArgument(0), (Long) call.getArgument(1));
            return result;
        }).when(orderSheetRepository).insertPayer(anyLong(), anyLong(), anyInt(), anyLong(), anyBoolean(), anyLong(),
                any());

        assertError(request(party.host(), party.id(), 3), 500, "INTERNAL_ERROR");
        assertThat(requestState(party.id())).isEqualTo(before);
    }

    // 그 앞의 알림은 실제로 INSERT한다
    private void failNotificationAt(int failing) {
        clearInvocations(noticeRepository, requestRepository);
        AtomicInteger calls = new AtomicInteger();
        doAnswer(call -> {
            if (calls.incrementAndGet() == failing) {
                throw new IllegalStateException("알림 저장 실패");
            }
            return call.callRealMethod();
        }).when(noticeRepository).insertNotification(anyLong(), anyString(), anyLong(), anyString(), any(), any());
    }

    private void recoverNotification() {
        doCallRealMethod().when(noticeRepository)
                .insertNotification(anyLong(), anyString(), anyLong(), anyString(), any(), any());
    }
}
