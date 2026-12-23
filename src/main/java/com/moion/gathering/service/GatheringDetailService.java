package com.moion.gathering.service;

import com.moion.gathering.dto.GatheringDetailResponse;
import com.moion.gathering.dto.GatheringDetailResponse.BlockedMember;
import com.moion.gathering.dto.GatheringDetailResponse.OrderSheet;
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
import com.moion.timeslot.config.StoreProperties;
import com.moion.timeslot.domain.RequestWindow;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;


@Service
public class GatheringDetailService {

    private static final String EDITING = "EDITING";

    private final MemberRepository members;
    private final GatheringDetailQueryRepository details;
    private final ParticipationRepository participations;
    private final InviteLinkRepository inviteLinks;
    private final InviteLinkUrlFactory urls;
    private final StoreProperties store;
    private final Clock clock;

    public GatheringDetailService(MemberRepository members, GatheringDetailQueryRepository details,
                                  ParticipationRepository participations, InviteLinkRepository inviteLinks,
                                  InviteLinkUrlFactory urls, StoreProperties store, Clock clock) {
        this.members = members;
        this.details = details;
        this.participations = participations;
        this.inviteLinks = inviteLinks;
        this.urls = urls;
        this.store = store;
        this.clock = clock;
    }

    // 회원 확인부터 마지막 목록까지 한 조회 시점에서 읽는다. 조회만 하므로 링크를 새로 발급하거나 잠그지 않는다
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public GatheringDetailResponse getDetail(long memberId, long gatheringId) {
        LocalDateTime now = LocalDateTime.now(clock);

        if (!members.existsByIdAndStatus(memberId, MemberStatus.ACTIVE)) {
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        }
        // 접근할 수 없으면 여기서 끝낸다. 메뉴·링크·주문서는 읽지 않는다
        AccessibleGathering gathering = details.findAccessible(memberId, gatheringId, store.id())
                .orElseThrow(() -> new BusinessException(ErrorCode.GATHERING_NOT_FOUND));
        // 모임은 항상 첫 링크와 함께 만들어진다. 이력이 없으면 데이터 오류이고, 조회가 새로 발급해 덮지 않는다
        LatestLink link = inviteLinks.findLatest(gatheringId)
                .orElseThrow(() -> new IllegalStateException("모임의 초대 링크 이력이 없습니다. gatheringId=" + gatheringId));

        if (EDITING.equals(gathering.status())) {
            return editing(gathering, link, memberId, now);
        }
        return locked(gathering, link);
    }

    // 편집 중: 지금 메뉴와 장바구니. 이전에 확정했던 주문서·요청·예약은 싣지 않는다
    private GatheringDetailResponse editing(AccessibleGathering gathering, LatestLink link, long memberId,
                                            LocalDateTime now) {
        Headcount headcount = participations.countCurrent(gathering.id());
        // 예약자가 아니면 null이고 응답에서 키가 빠진다. 예약자는 차단이 없어도 빈 배열을 받는다
        List<BlockedMember> blockedMembers = gathering.hostMemberId() == memberId
                ? details.findBlockedMembers(gathering.id())
                : null;
        return new GatheringDetailResponse(gathering.id(), gathering.status(), gathering.draftRevision(),
                gathering.timeSlotId(), headcount.visitorCount(), headcount.payerCount(),
                details.findOrderableMenus(store.id()), details.findCartItems(gathering.id(), store.id()),
                null, usableLink(gathering, link, now), null, null,
                link.version(), toOffset(gathering.joinedAt()), blockedMembers);
    }

    // 확정 뒤: 유효한 주문서 한 장과 거기에 연결된 요청·예약. 인원도 주문서에 적힌 값을 쓴다
    private GatheringDetailResponse locked(AccessibleGathering gathering, LatestLink link) {
        List<ValidOrderSheet> sheets = details.findValidOrderSheets(gathering.id(), gathering.timeSlotId());
        if (sheets.size() != 1) {
            throw new IllegalStateException("확정된 모임의 유효한 주문서가 한 장이 아닙니다. gathering="
                    + gathering.id() + ", count=" + sheets.size());
        }
        ValidOrderSheet sheet = sheets.get(0);
        OrderSheet orderSheet = new OrderSheet(sheet.id(), sheet.version(),
                details.findOrderItems(sheet.id(), store.id()), sheet.totalAmount());
        return new GatheringDetailResponse(gathering.id(), gathering.status(), gathering.draftRevision(),
                gathering.timeSlotId(), sheet.visitorCount(), sheet.payerCount(),
                List.of(), List.of(), orderSheet, null, sheet.storeRequestId(), sheet.reservationId(),
                link.version(), toOffset(gathering.joinedAt()), null);
    }

    // 마지막 링크가 유효하고 참여 마감 전(정각 포함)일 때만 주소를 준다
    private InviteLinkResponse usableLink(AccessibleGathering gathering, LatestLink link, LocalDateTime now) {
        RequestWindow window = new RequestWindow(gathering.startsAt(), gathering.openTime(), gathering.closeTime());
        if (!link.valid() || now.isAfter(window.lastRequestAt())) {
            return null;
        }
        return new InviteLinkResponse(link.version(), urls.urlOf(link.token()));
    }

    // DB의 서울 현지 시각에 +09:00을 붙인다. 마이크로초는 그대로 남는다
    private OffsetDateTime toOffset(LocalDateTime local) {
        return local.atZone(clock.getZone()).toOffsetDateTime();
    }
}
