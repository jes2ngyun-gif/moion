package com.moion.gathering.service;

import com.moion.gathering.repository.GatheringDetailQueryRepository;
import com.moion.gathering.repository.GatheringRepository;
import com.moion.gathering.repository.GatheringRepository.LockedGathering;
import com.moion.gathering.repository.ParticipationRepository;
import com.moion.gathering.repository.ParticipationRepository.CurrentMember;
import com.moion.global.api.BusinessException;
import com.moion.global.api.ErrorCode;
import com.moion.member.domain.MemberStatus;
import com.moion.member.repository.MemberRepository;
import com.moion.timeslot.config.StoreProperties;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

// 분담안을 바꾸는 요청이 공통으로 지나는 문. 모임을 잠그고, 지금도 편집할 수 있는 참여자의 최신 화면인지 확인한다
// 잠금은 트랜잭션이 끝나면 풀린다. 그래서 트랜잭션을 연 서비스 안에서만 호출한다
@Component
public class EditingGatheringGuard {

    private final MemberRepository members;
    private final GatheringDetailQueryRepository details;
    private final GatheringRepository gatherings;
    private final ParticipationRepository participations;
    private final StoreProperties store;

    public EditingGatheringGuard(MemberRepository members, GatheringDetailQueryRepository details,
                                 GatheringRepository gatherings, ParticipationRepository participations,
                                 StoreProperties store) {
        this.members = members;
        this.details = details;
        this.gatherings = gatherings;
        this.participations = participations;
        this.store = store;
    }

    public EditingGathering lock(long memberId, long gatheringId, int draftRevision) {
        // 1. 잠그기 전에 관계만 본다. 무관한 계정이 남의 모임을 잠그지 못하게 한다
        if (!members.existsByIdAndStatus(memberId, MemberStatus.ACTIVE)) {
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        }
        requireParticipant(memberId, gatheringId);

        // 2. 초대 참여와 같은 모임 -> 회원 순서로 잠근다. 순서가 엇갈리면 두 요청이 서로를 기다릴 수 있다
        LockedGathering gathering = gatherings.lockById(gatheringId)
                .orElseThrow(() -> new BusinessException(ErrorCode.GATHERING_NOT_FOUND));
        if (!participations.lockActiveMember(memberId)) {
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        }

        // 3. 기다리는 동안 나갔거나 모임이 끝났을 수 있어 처음부터 다시 본다
        requireParticipant(memberId, gatheringId);
        if (!gathering.isEditing()) {
            throw new BusinessException(ErrorCode.GATHERING_NOT_EDITABLE);
        }
        if (gathering.draftRevision() != draftRevision) {
            throw new BusinessException(ErrorCode.DRAFT_REVISION_MISMATCH);
        }
        return new EditingGathering(gathering, readUnits(gathering, memberId));
    }

    // 없는 모임, 종료된 모임, 남의 모임, 나간 모임을 구분하지 않고 같은 404로 답한다
    private void requireParticipant(long memberId, long gatheringId) {
        if (details.findAccessible(memberId, gatheringId, store.id()).isEmpty()) {
            throw new BusinessException(ErrorCode.GATHERING_NOT_FOUND);
        }
    }

    // 회원 번호별 몫. 한 줄이라도 잘못됐으면 그 사람만 빼고 나누지 않고 멈춘다
    private Map<Long, Integer> readUnits(LockedGathering gathering, long memberId) {
        List<CurrentMember> current = participations.findCurrentMembers(gathering.id());
        Map<Long, Integer> unitsByMember = new HashMap<>();
        for (CurrentMember member : current) {
            boolean sameSlot = member.timeSlotId() == gathering.timeSlotId()
                    && member.activeSlotId() != null && member.activeSlotId() == gathering.timeSlotId();
            boolean validUnits = member.shareUnits() >= 1 && member.shareUnits() <= member.visitorCount();
            if (!sameSlot || !validUnits
                    || unitsByMember.put(member.memberId(), member.shareUnits()) != null) {
                throw new IllegalStateException("참여 정보가 모임과 맞지 않습니다. participantId="
                        + member.participantId());
            }
        }
        if (!unitsByMember.containsKey(gathering.hostMemberId()) || !unitsByMember.containsKey(memberId)) {
            throw new IllegalStateException("예약자나 요청자가 참여 명단에 없습니다. gatheringId=" + gathering.id());
        }
        return unitsByMember;
    }

    // 잠근 모임과 현재 참여자의 몫
    public record EditingGathering(LockedGathering gathering, Map<Long, Integer> unitsByMember) {
    }
}
