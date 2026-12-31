package com.moion.gathering.service;

import com.moion.gathering.dto.FinalCheckResponse.Participant;
import com.moion.gathering.repository.ConfirmationRepository.MemberConfirmation;
import com.moion.gathering.domain.AmountConfirmation;
import com.moion.gathering.domain.ConfirmationPolicy;
import com.moion.gathering.domain.DraftAmounts;
import com.moion.gathering.domain.ShareExclusion;
import com.moion.gathering.dto.FinalCheckResponse;
import com.moion.gathering.repository.CartRepository;
import com.moion.gathering.repository.ConfirmationRepository;
import com.moion.gathering.repository.GatheringDetailQueryRepository;
import com.moion.gathering.repository.GatheringDetailQueryRepository.AccessibleGathering;
import com.moion.gathering.repository.ParticipationRepository;
import com.moion.global.api.BusinessException;
import com.moion.global.api.ErrorCode;
import com.moion.member.domain.MemberStatus;
import com.moion.member.repository.MemberRepository;
import com.moion.timeslot.config.StoreProperties;
import com.moion.gathering.repository.ParticipationRepository.CurrentMember;
import com.moion.gathering.dto.FinalCheckResponse.RefundTerms;
import java.time.Clock;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class FinalCheckService {

    private static final String EDITING = "EDITING";
    private static final String NOTICE = "예약 확정 후 한 사람만 불참해도 그 사람의 결제만 따로 취소할 수 없어요. "
            + "예약 전체 취소는 예약자만 신청할 수 있어요.";

    private final MemberRepository members;
    private final GatheringDetailQueryRepository details;
    private final ParticipationRepository participations;
    private final CartRepository carts;
    private final ConfirmationRepository confirmations;
    private final StoreProperties store;
    private final Clock clock;

    public FinalCheckService(MemberRepository members, GatheringDetailQueryRepository details,
                             ParticipationRepository participations, CartRepository carts,
                             ConfirmationRepository confirmations, StoreProperties store, Clock clock) {
        this.members = members;
        this.details = details;
        this.participations = participations;
        this.carts = carts;
        this.confirmations = confirmations;
        this.store = store;
        this.clock = clock;
    }

    // 버전, 금액, 확인 여부를 한 조회 시점에서 읽는다. 도중에 누가 메뉴를 바꿔도 옛 버전에 새 금액이 섞이지 않는다
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public FinalCheckResponse getFinalCheck(long memberId, long gatheringId) {
        // 1. 볼 수 있는 사람과 볼 수 있는 상태인지 확인한다. 거부할 요청이면 금액을 읽지 않는다
        if (!members.existsByIdAndStatus(memberId, MemberStatus.ACTIVE)) {
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        }
        AccessibleGathering gathering = details.findAccessible(memberId, gatheringId, store.id())
                .orElseThrow(() -> new BusinessException(ErrorCode.GATHERING_NOT_FOUND));
        if (!EDITING.equals(gathering.status())) {
            throw new BusinessException(ErrorCode.GATHERING_NOT_EDITABLE);
        }
        long hostId = gathering.hostMemberId();

        // 2. 지금 장바구니를 지금 명단으로 나눈다
        List<CurrentMember> current = participations.findCurrentMembers(gatheringId);
        CurrentRoster.requireValid(current, gatheringId, gathering.timeSlotId(), hostId, memberId);
        Map<Long, Integer> visitors = current.stream()
                .collect(Collectors.toMap(CurrentMember::memberId, CurrentMember::visitorCount));
        Map<Long, Integer> units = current.stream()
                .collect(Collectors.toMap(CurrentMember::memberId, CurrentMember::shareUnits));
        long total = carts.currentTotal(gatheringId, store.id());
        Map<Long, Long> amounts = DraftAmounts.split(total, hostId, units);
        Map<Long, ShareExclusion> exclusions = DraftAmounts.shareExclusions(total, hostId, visitors, units);

        // 3. 저장된 확인이 지금 내용과 같은지 한 명씩 대조한다
        boolean isHost = hostId == memberId;
        List<MemberConfirmation> rows = confirmations.findLatest(gatheringId, gathering.draftRevision(), isHost);
        requireSameMembers(current, rows, gatheringId);
        boolean myConfirmed = false;
        List<Participant> participants = new ArrayList<>();
        List<Long> ineligibleMemberIds = new ArrayList<>();
        for (MemberConfirmation row : rows) {
            long id = row.memberId();
            AmountConfirmation now = new AmountConfirmation(gathering.draftRevision(), gathering.timeSlotId(),
                    amounts.get(id), units.get(id), exclusions.get(id));
            boolean confirmed = ConfirmationPolicy.isConfirmed(row.latest(), now, row.reconfirmFrom());
            if (id == memberId) {
                myConfirmed = confirmed;
            }
            participants.add(new Participant(id, row.name(), visitors.get(id) - 1, confirmed,
                    toOffset(row.joinedAt())));
            if (!isChargeable(amounts.get(id))) {
                ineligibleMemberIds.add(id);
            }
        }
        ineligibleMemberIds.sort(null);

        // 4. 명단과 금액이 모자란 회원은 예약자에게만 준다. 일반 참여자에게는 null이라 응답에서 키가 빠진다
        long myAmount = amounts.get(memberId);
        int myCompanionCount = visitors.get(memberId) - 1;
        return new FinalCheckResponse(gatheringId, gathering.draftRevision(), gathering.timeSlotId(),
                toOffset(gathering.startsAt()), sum(visitors), sum(units), total,
                myCompanionCount, units.get(memberId), myAmount, myConfirmed, exclusions.get(memberId),
                refundTerms(myAmount), NOTICE, isChargeable(myAmount),
                ConfirmationPolicy.MINIMUM_CHARGE_AMOUNT,
                isHost ? participants : null, isHost ? ineligibleMemberIds : null);
    }

    // 명단과 확인 기록은 따로 읽는다. 두 목록의 사람이 다르면 누군가를 빠뜨린 채 보여 주지 않고 멈춘다
    private static void requireSameMembers(List<CurrentMember> current, List<MemberConfirmation> rows,
                                           long gatheringId) {
        List<Long> expected = current.stream().map(CurrentMember::memberId).toList();
        List<Long> actual = rows.stream().map(MemberConfirmation::memberId).toList();
        if (!expected.equals(actual)) {
            throw new IllegalStateException("참여 명단과 확인 기록의 회원이 다릅니다. gatheringId=" + gatheringId);
        }
    }

    private static RefundTerms refundTerms(long amount) {
        long noShowPenalty = ConfirmationPolicy.noShowPenalty(amount);
        return new RefundTerms(ConfirmationPolicy.FREE_CANCEL_MINUTES,
                ConfirmationPolicy.LATE_CANCEL_PENALTY_PERCENT, ConfirmationPolicy.NO_SHOW_PENALTY_PERCENT,
                noShowPenalty, amount - noShowPenalty);
    }

    private static boolean isChargeable(long amount) {
        return ConfirmationPolicy.isChargeable(amount, ConfirmationPolicy.MINIMUM_CHARGE_AMOUNT);
    }

    private static int sum(Map<Long, Integer> countByMember) {
        return countByMember.values().stream().mapToInt(Integer::intValue).sum();
    }

    // DB의 서울 현지 시각에 +09:00을 붙인다. 마이크로초는 그대로 남는다
    private OffsetDateTime toOffset(LocalDateTime local) {
        return local.atZone(clock.getZone()).toOffsetDateTime();
    }

}
