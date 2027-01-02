package com.moion.gathering.service;

import com.moion.gathering.repository.ConfirmationRepository.MemberConfirmation;
import com.moion.gathering.repository.ParticipationRepository.CurrentMember;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

// 금액을 나누기 전에 현재 참여 명단이 모임, 확인 기록과 맞는지 확인한다
// 한 줄이라도 잘못됐으면 그 사람만 빼고 나누지 않고 멈춘다
final class CurrentRoster {

    private CurrentRoster() {
    }

    static void requireValid(List<CurrentMember> current, long gatheringId, long timeSlotId,
                             long hostMemberId, long memberId) {
        Set<Long> memberIds = new HashSet<>();
        for (CurrentMember member : current) {
            boolean sameSlot = member.timeSlotId() == timeSlotId
                    && member.activeSlotId() != null && member.activeSlotId() == timeSlotId;
            boolean validUnits = member.shareUnits() >= 1 && member.shareUnits() <= member.visitorCount();
            if (!sameSlot || !validUnits || !memberIds.add(member.memberId())) {
                throw new IllegalStateException("참여 정보가 모임과 맞지 않습니다. participantId="
                        + member.participantId());
            }
        }
        if (!memberIds.contains(hostMemberId) || !memberIds.contains(memberId)) {
            throw new IllegalStateException("예약자나 요청자가 참여 명단에 없습니다. gatheringId=" + gatheringId);
        }
    }

    // 명단과 확인 기록은 따로 읽는다. 두 목록의 사람이 다르면 누군가를 빠뜨린 채 보여 주거나 저장하지 않고 멈춘다
    static void requireSameMembers(List<CurrentMember> current, List<MemberConfirmation> rows, long gatheringId) {
        List<Long> expected = current.stream().map(CurrentMember::memberId).toList();
        List<Long> actual = rows.stream().map(MemberConfirmation::memberId).toList();
        if (!expected.equals(actual)) {
            throw new IllegalStateException("참여 명단과 확인 기록의 회원이 다릅니다. gatheringId=" + gatheringId);
        }
    }
}
