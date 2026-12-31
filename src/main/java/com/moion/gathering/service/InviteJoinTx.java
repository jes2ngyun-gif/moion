package com.moion.gathering.service;

import com.moion.gathering.domain.DraftAmounts;
import com.moion.gathering.domain.DraftAmounts.Draft;
import com.moion.gathering.dto.InviteJoinResponse;
import com.moion.gathering.repository.CartRepository;
import com.moion.gathering.repository.GatheringRepository;
import com.moion.gathering.repository.GatheringRepository.JoinSlot;
import com.moion.gathering.repository.GatheringRepository.LockedGathering;
import com.moion.gathering.repository.InviteLinkRepository;
import com.moion.gathering.repository.ParticipationRepository;
import com.moion.gathering.repository.ParticipationRepository.CurrentMember;
import com.moion.gathering.repository.ParticipationRepository.PastParticipation;
import com.moion.global.api.BusinessException;
import com.moion.global.api.DuplicateSlotParticipationException;
import com.moion.global.api.ErrorCode;
import com.moion.member.domain.MemberStatus;
import com.moion.member.repository.MemberRepository;
import com.moion.timeslot.config.StoreProperties;
import com.moion.timeslot.domain.RequestWindow;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

// 초대 참여의 트랜잭션 한 번. 호출하는 쪽(InviteJoinService)과 다른 빈이어야 트랜잭션이 적용된다
@Component
public class InviteJoinTx {

    private final MemberRepository members;
    private final InviteLinkRepository inviteLinks;
    private final GatheringRepository gatherings;
    private final ParticipationRepository participations;
    private final CartRepository carts;
    private final StoreProperties store;
    private final Clock clock;

    public InviteJoinTx(MemberRepository members, InviteLinkRepository inviteLinks, GatheringRepository gatherings,
                        ParticipationRepository participations, CartRepository carts, StoreProperties store,
                        Clock clock) {
        this.members = members;
        this.inviteLinks = inviteLinks;
        this.gatherings = gatherings;
        this.participations = participations;
        this.carts = carts;
        this.store = store;
        this.clock = clock;
    }

    // READ_COMMITTED라야 잠금을 기다리는 동안 커밋된 변경(링크 폐기, 다른 사람의 참여)이 다음 조회에 보인다
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public JoinResult joinOnce(long memberId, String token) {
        // 1. 어느 모임을 잠글지만 찾는다. 여기서 읽은 것으로 참여 여부를 판단하지 않는다
        if (!members.existsByIdAndStatus(memberId, MemberStatus.ACTIVE)) {
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        }
        if (!InviteTokenGenerator.hasIssuedFormat(token)) {
            throw new BusinessException(ErrorCode.INVITE_UNAVAILABLE);
        }
        long gatheringId = inviteLinks.findGatheringId(token)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVITE_UNAVAILABLE));

        // 2. 모임 -> 회원 순서로 잠근다. 마지막 한 자리 경합은 모임 행에서, 같은 회원의 경합은 회원 행에서 줄을 선다
        LockedGathering gathering = gatherings.lockById(gatheringId)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVITE_UNAVAILABLE));
        if (!participations.lockActiveMember(memberId)) {
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        }

        // 3. 잠근 뒤 처음부터 다시 검사한다. 이미 참여 중이어도 링크가 무효면 성공으로 답하지 않는다
        JoinSlot slot = gatherings.findJoinSlot(store.id(), gathering.timeSlotId())
                .orElseThrow(() -> new BusinessException(ErrorCode.INVITE_UNAVAILABLE));
        if (gathering.isClosed() || !inviteLinks.isLatestValid(gatheringId, token)) {
            throw new BusinessException(ErrorCode.INVITE_UNAVAILABLE);
        }
        if (participations.isBlocked(gatheringId, memberId)) {
            throw new BusinessException(ErrorCode.PARTICIPATION_BLOCKED);
        }
        if (!gathering.isEditing()) {
            throw new BusinessException(ErrorCode.GATHERING_NOT_EDITABLE);
        }
        // 시각은 잠금 대기가 끝난 지금 읽는다. 기다리는 동안 마감이 지났으면 거부한다
        LocalDateTime now = LocalDateTime.now(clock);
        RequestWindow window = new RequestWindow(slot.startsAt(), slot.openTime(), slot.closeTime());
        if (now.isAfter(window.lastRequestAt())) {
            throw new BusinessException(ErrorCode.REQUEST_WINDOW_CLOSED);
        }

        // 4. 이미 참여 중이면 정원이 찼어도 현재 상태 그대로 답하고 아무것도 쓰지 않는다
        List<CurrentMember> current = participations.findCurrentMembers(gatheringId);
        requireSameSlot(current, gathering.timeSlotId());
        int visitorCount = current.stream().mapToInt(CurrentMember::visitorCount).sum();
        if (current.stream().anyMatch(member -> member.memberId() == memberId)) {
            return new JoinResult(false, new InviteJoinResponse(gatheringId, memberId, "JOINED",
                    visitorCount, gathering.draftRevision()));
        }

        // 5. 같은 회차의 다른 모임, 매장의 1건당 최대 방문 인원. 회차의 남은 좌석은 매장이 수락할 때 본다
        Optional<Long> other = participations.findActiveGatheringId(memberId, gathering.timeSlotId());
        if (other.isPresent()) {
            throw new DuplicateSlotParticipationException(other.get());
        }
        if (visitorCount + 1 > slot.maxParty()) {
            throw new BusinessException(ErrorCode.PARTY_SIZE_OUT_OF_RANGE);
        }

        // 6. 저장하기 전에 담긴 메뉴의 단가를 잡아 두고 합계를 읽는다. 나누는 동안 가격이 바뀌지 않는다
        long total = carts.lockAndReadCurrentTotal(gatheringId, store.id());

        // 7. 참여, 다시 확인할 사람의 기준, 분담안(주문 내용) 버전을 함께 저장한다. 하나라도 실패하면 모두 되돌린다
        int newRevision = Math.incrementExact(gathering.draftRevision());
        saveParticipation(gathering, memberId, newRevision, now.truncatedTo(ChronoUnit.MICROS));
        List<Long> changed = membersToReconfirm(gathering, current, memberId, total);
        if (!changed.isEmpty()) {
            participations.requireReconfirm(gatheringId, changed, newRevision);
        }
        gatherings.updateDraftRevision(gatheringId, gathering.draftRevision(), newRevision);

        return new JoinResult(true, new InviteJoinResponse(gatheringId, memberId, "JOINED",
                visitorCount + 1, newRevision));
    }

    // 롤백된 뒤 새 읽기 트랜잭션에서, 이 초대의 모임이 아닌 본인의 같은 회차 모임을 찾는다
    @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
    public Optional<Long> findOtherGathering(long memberId, String token) {
        return inviteLinks.findGatheringId(token)
                .flatMap(gatheringId -> gatherings.findSlotId(gatheringId)
                        .flatMap(slotId -> participations.findActiveGatheringId(memberId, slotId))
                        .filter(found -> !found.equals(gatheringId)));
    }

    // 처음이면 새 행, 나갔거나 내보내진 적이 있으면 그 행을 다시 쓴다(모임·회원마다 한 행)
    private void saveParticipation(LockedGathering gathering, long memberId, int newRevision, LocalDateTime joinedAt) {
        Optional<PastParticipation> past = participations.findPast(gathering.id(), memberId);
        if (past.isEmpty()) {
            participations.insertJoined(gathering.id(), memberId, gathering.timeSlotId(), newRevision, joinedAt);
            return;
        }
        // 예전에 데려오기로 한 동반인은 되살리지 않는다. 금액 확인·동의 기록은 지우지 않고 재확인 기준만 올린다
        participations.deleteCompanions(past.get().id());
        // 다시 참여한 시각은 이전 참여 시각보다 반드시 늦어야 두 참여를 구별할 수 있다
        LocalDateTime distinct = joinedAt.isAfter(past.get().joinedAt())
                ? joinedAt : past.get().joinedAt().plus(1, ChronoUnit.MICROS);
        participations.reactivate(past.get().id(), gathering.timeSlotId(), newRevision, distinct);
    }

    // 같은 합계를 참여 전 명단과 참여 후 명단으로 나눠, 다시 확인받을 기존 참여자를 고른다. 새 참여자는 1명, 1몫이다
    private static List<Long> membersToReconfirm(LockedGathering gathering, List<CurrentMember> current,
                                                 long newMemberId, long total) {
        Map<Long, Integer> visitors = new HashMap<>();
        Map<Long, Integer> units = new HashMap<>();
        for (CurrentMember member : current) {
            visitors.put(member.memberId(), member.visitorCount());
            units.put(member.memberId(), member.shareUnits());
        }
        Draft before = new Draft(total, Map.copyOf(visitors), Map.copyOf(units));
        visitors.put(newMemberId, 1);
        units.put(newMemberId, 1);
        return DraftAmounts.membersToReconfirm(gathering.hostMemberId(), before, new Draft(total, visitors, units));
    }

    // 참여 행의 회차가 모임과 다르면 데이터가 잘못된 것이다. 일부를 빼고 세지 않고 멈춘다
    private static void requireSameSlot(List<CurrentMember> current, long slotId) {
        for (CurrentMember member : current) {
            if (member.timeSlotId() != slotId || member.activeSlotId() == null || member.activeSlotId() != slotId) {
                throw new IllegalStateException("참여 회차가 모임과 다릅니다. participantId=" + member.participantId());
            }
        }
    }
}
