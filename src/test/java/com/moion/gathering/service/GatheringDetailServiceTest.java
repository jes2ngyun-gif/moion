package com.moion.gathering.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.moion.gathering.config.InviteProperties;
import com.moion.gathering.dto.GatheringDetailResponse;
import com.moion.gathering.dto.GatheringDetailResponse.BlockedMember;
import com.moion.gathering.dto.GatheringDetailResponse.OrderItem;
import com.moion.gathering.dto.InviteLinkResponse;
import com.moion.gathering.repository.GatheringDetailQueryRepository;
import com.moion.gathering.repository.GatheringDetailQueryRepository.AccessibleGathering;
import com.moion.gathering.repository.GatheringDetailQueryRepository.ValidOrderSheet;
import com.moion.gathering.repository.InviteLinkRepository;
import com.moion.gathering.repository.InviteLinkRepository.LatestLink;
import com.moion.gathering.repository.ParticipationRepository;
import com.moion.gathering.repository.ParticipationRepository.Headcount;
import com.moion.global.api.BusinessException;
import com.moion.global.api.ErrorCode;
import com.moion.member.domain.MemberStatus;
import com.moion.member.repository.MemberRepository;
import com.moion.member.supprot.MutableClock;
import com.moion.timeslot.config.StoreProperties;
import java.net.URI;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

// DB 없이 접근 거부 순서, 링크를 보여 주는 조건, 편집·확정 응답의 차이를 본다
class GatheringDetailServiceTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDate DAY = LocalDate.of(2026, 12, 20);
    private static final long STORE = 900001;
    private static final long HOST = 42;
    private static final long GUEST = 43;
    private static final long GATHERING = 10;
    private static final long SLOT = 5;
    private static final String TOKEN = "unit-test-token";

    private final MemberRepository members = mock(MemberRepository.class);
    private final GatheringDetailQueryRepository details = mock(GatheringDetailQueryRepository.class);
    private final ParticipationRepository participations = mock(ParticipationRepository.class);
    private final InviteLinkRepository inviteLinks = mock(InviteLinkRepository.class);
    private final MutableClock clock = new MutableClock(DAY.atTime(16, 0).atZone(SEOUL).toInstant(), SEOUL);
    private final GatheringDetailService service = new GatheringDetailService(members, details, participations,
            inviteLinks, new InviteLinkUrlFactory(new InviteProperties(URI.create("https://moion.example")),
            new MockEnvironment()),
            new StoreProperties(STORE), clock);

    @BeforeEach
    void prepare() {
        when(members.existsByIdAndStatus(anyLong(), eq(MemberStatus.ACTIVE))).thenReturn(true);
        when(participations.countCurrent(GATHERING)).thenReturn(new Headcount(3, 2));
        latest(new LatestLink(2, TOKEN, true));
    }

    @Test
    @DisplayName("활성 회원이 아니면 모임을 읽지 않고 401이다")
    void rejectsInactiveMemberFirst() {
        when(members.existsByIdAndStatus(HOST, MemberStatus.ACTIVE)).thenReturn(false);

        assertThatThrownBy(() -> service.getDetail(HOST, GATHERING))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.AUTH_REQUIRED));
        verifyNoInteractions(details, participations, inviteLinks);
    }

    @Test
    @DisplayName("접근할 수 없는 모임이면 404이고 링크·인원·메뉴·주문서를 읽지 않는다")
    void stopsWhenNotAccessible() {
        when(details.findAccessible(GUEST, GATHERING, STORE)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getDetail(GUEST, GATHERING))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.GATHERING_NOT_FOUND));
        verify(details, never()).findOrderableMenus(anyLong());
        verify(details, never()).findValidOrderSheets(anyLong(), anyLong());
        verifyNoInteractions(participations, inviteLinks);
    }

    @Test
    @DisplayName("링크 주소는 마감 17:00 정각까지 주고 1마이크로초 뒤에는 null이다. 마지막 버전은 그대로다")
    void hidesLinkAfterDeadline() {
        editing(HOST);

        at(DAY.atTime(17, 0));
        assertThat(service.getDetail(HOST, GATHERING).inviteLink())
                .isEqualTo(new InviteLinkResponse(2, "https://moion.example/i/" + TOKEN));

        at(DAY.atTime(17, 0).plusNanos(1_000));
        GatheringDetailResponse closed = service.getDetail(HOST, GATHERING);
        assertThat(closed.inviteLink()).isNull();
        assertThat(closed.lastInviteVersion()).isEqualTo(2);
    }

    @Test
    @DisplayName("마지막 링크가 닫혔으면 마감 전이어도 null이고, 링크 이력이 아예 없으면 서버 오류다")
    void neverRevivesClosedLink() {
        editing(HOST);

        latest(new LatestLink(2, TOKEN, false));
        assertThat(service.getDetail(HOST, GATHERING).inviteLink()).isNull();

        when(inviteLinks.findLatest(GATHERING)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getDetail(HOST, GATHERING)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("차단 목록은 편집 중인 예약자만 조회한다. 일반 참여자는 읽지도 않고 null이다")
    void readsBlockedMembersOnlyForHost() {
        editing(GUEST);
        assertThat(service.getDetail(GUEST, GATHERING).blockedMembers()).isNull();
        verify(details, never()).findBlockedMembers(anyLong());

        editing(HOST);
        when(details.findBlockedMembers(GATHERING)).thenReturn(List.of(new BlockedMember(44, 71, "차단된 회원")));
        GatheringDetailResponse response = service.getDetail(HOST, GATHERING);
        assertThat(response.blockedMembers()).hasSize(1);
        assertThat(response.toString()).doesNotContain("차단된 회원").doesNotContain(TOKEN);
    }

    @Test
    @DisplayName("확정 상태에서는 주문서의 인원과 품목만 쓰고 현재 메뉴·장바구니·차단 목록을 읽지 않는다")
    void readsOnlyOrderSheetWhenLocked() {
        accessible(HOST, "EDIT_LOCKED");
        when(details.findValidOrderSheets(GATHERING, SLOT))
                .thenReturn(List.of(new ValidOrderSheet(118, 2, 6, 5, 120_000, 131L, null)));
        when(details.findOrderItems(118, STORE))
                .thenReturn(List.of(new OrderItem(8, "고기 1인분", 20_000, 6, 120_000)));

        GatheringDetailResponse response = service.getDetail(HOST, GATHERING);

        assertThat(response.visitorCount()).isEqualTo(6);
        assertThat(response.payerCount()).isEqualTo(5);
        assertThat(response.orderSheet().totalAmount()).isEqualTo(120_000);
        assertThat(response.storeRequestId()).isEqualTo(131);
        assertThat(response.reservationId()).isNull();
        // 링크 행이 아직 유효로 남아 있어도 확정 상태에서는 주소를 주지 않는다
        assertThat(response.inviteLink()).isNull();
        assertThat(response.lastInviteVersion()).isEqualTo(2);
        assertThat(response.menus()).isEmpty();
        assertThat(response.cartItems()).isEmpty();
        assertThat(response.blockedMembers()).isNull();
        verify(details, never()).findOrderableMenus(anyLong());
        verify(details, never()).findCartItems(anyLong(), anyLong());
        verify(details, never()).findBlockedMembers(anyLong());
        verifyNoInteractions(participations);
    }

    @Test
    @DisplayName("확정 상태인데 유효한 주문서가 없거나 두 장이면 하나를 고르지 않고 서버 오류다")
    void failsUnlessExactlyOneValidSheet() {
        accessible(HOST, "EDIT_LOCKED");

        when(details.findValidOrderSheets(GATHERING, SLOT)).thenReturn(List.of());
        assertThatThrownBy(() -> service.getDetail(HOST, GATHERING)).isInstanceOf(IllegalStateException.class);

        ValidOrderSheet sheet = new ValidOrderSheet(118, 2, 6, 6, 120_000, 131L, null);
        when(details.findValidOrderSheets(GATHERING, SLOT)).thenReturn(List.of(sheet, sheet));
        assertThatThrownBy(() -> service.getDetail(HOST, GATHERING)).isInstanceOf(IllegalStateException.class);
        verify(details, never()).findOrderItems(anyLong(), anyLong());
    }

    private void editing(long memberId) {
        accessible(memberId, "EDITING");
    }

    // 19시 회차, 영업 11:00~23:00. 참여 마감은 17:00이다
    private void accessible(long memberId, String status) {
        when(details.findAccessible(memberId, GATHERING, STORE)).thenReturn(Optional.of(new AccessibleGathering(
                GATHERING, HOST, status, 7, SLOT, DAY.atTime(12, 0), DAY.atTime(19, 0),
                LocalTime.of(11, 0), LocalTime.of(23, 0))));
    }

    private void latest(LatestLink link) {
        when(inviteLinks.findLatest(GATHERING)).thenReturn(Optional.of(link));
    }

    private void at(LocalDateTime seoulTime) {
        clock.set(seoulTime.atZone(SEOUL).toInstant());
    }
}
