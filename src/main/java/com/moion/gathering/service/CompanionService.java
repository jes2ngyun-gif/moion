package com.moion.gathering.service;

import com.moion.gathering.domain.CompanionComposition;
import com.moion.gathering.domain.DraftAmounts;
import com.moion.gathering.domain.DraftAmounts.Draft;
import com.moion.gathering.dto.CompanionRequest;
import com.moion.gathering.dto.CompanionResponse;
import com.moion.gathering.repository.CartRepository;
import com.moion.gathering.repository.GatheringRepository;
import com.moion.gathering.repository.GatheringRepository.JoinSlot;
import com.moion.gathering.repository.GatheringRepository.LockedGathering;
import com.moion.gathering.repository.ParticipationRepository;
import com.moion.gathering.service.EditingGatheringGuard.EditingGathering;
import com.moion.global.api.BusinessException;
import com.moion.global.api.ErrorCode;
import com.moion.timeslot.config.StoreProperties;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

// 내 동반인 구성을 통째로 바꾼다. 동반인, 다시 확인할 사람의 재확인 기준, 분담안(주문 내용) 버전을 함께 저장한다
@Service
public class CompanionService {

    private final EditingGatheringGuard guard;
    private final GatheringRepository gatherings;
    private final ParticipationRepository participations;
    private final CartRepository carts;
    private final StoreProperties store;

    public CompanionService(EditingGatheringGuard guard, GatheringRepository gatherings,
                            ParticipationRepository participations, CartRepository carts, StoreProperties store) {
        this.guard = guard;
        this.gatherings = gatherings;
        this.participations = participations;
        this.carts = carts;
        this.store = store;
    }

    // 장바구니 편집, 초대 참여와 같은 모임 잠금을 쓴다. 마지막 한 자리에 초대 참여가 겹쳐도 한쪽만 들어간다
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CompanionResponse replaceMine(long memberId, long gatheringId, CompanionRequest request) {
        EditingGathering editing = guard.lock(memberId, gatheringId, request.draftRevision());
        if (!request.validUnits()) {
            throw new BusinessException(ErrorCode.INVALID_SHARE_UNITS);
        }
        LockedGathering gathering = editing.gathering();
        Map<Long, Integer> visitors = editing.visitorsByMember();
        Map<Long, Integer> units = editing.unitsByMember();

        // 1. 지금 구성과 같으면 아무것도 쓰지 않는다. 방문 인원과 몫에는 본인 1명이 들어 있어 빼고 비교한다
        CompanionComposition saved = new CompanionComposition(visitors.get(memberId) - 1, units.get(memberId) - 1);
        CompanionComposition wanted = request.companions();
        int visitorCount = visitors.values().stream().mapToInt(Integer::intValue).sum();
        if (wanted.equals(saved)) {
            return response(gatheringId, memberId, wanted, visitorCount, gathering.draftRevision());
        }

        // 2. 내 동반인을 바꾼 뒤의 방문 인원이 매장의 1건당 최대를 넘으면 거부한다. 0몫도 자리에 앉으므로 센다
        long newVisitorCount = (long) visitorCount -saved.count() + wanted.count();
        if (newVisitorCount > maxParty(gathering)) {
            throw new BusinessException(ErrorCode.PARTY_SIZE_OUT_OF_RANGE);
        }

        // 3. 총액은 그대로 두고 내 인원과 몫만 바꿔, 전후로 달라진 사람을 모두 찾는다. 다른 사람의 동의 내용도 바뀔 수 있다
        long total = carts.lockAndReadCurrentTotal(gatheringId, store.id());
        Map<Long, Integer> newVisitors = new HashMap<>(visitors);
        Map<Long, Integer> newUnits = new HashMap<>(units);
        newVisitors.put(memberId, 1 + wanted.count());
        newUnits.put(memberId, 1 + wanted.oneCount());
        List<Long> toReconfirm = DraftAmounts.membersToReconfirm(gathering.hostMemberId(),
                new Draft(total, visitors, units), new Draft(total, newVisitors, newUnits));

        // 4. 셋 중 하나라도 실패하면 지운 동반인까지 모두 되돌린다
        int newRevision = Math.incrementExact(gathering.draftRevision());
        participations.replaceCompanions(editing.participantId(), saved.count(), wanted.count(), wanted.oneCount());
        if (!toReconfirm.isEmpty()) {
            participations.requireReconfirm(gatheringId, toReconfirm, newRevision);
        }
        gatherings.updateDraftRevision(gatheringId, gathering.draftRevision(), newRevision);
        return response(gatheringId, memberId, wanted, Math.toIntExact(newVisitorCount), newRevision);
    }

    private int maxParty(LockedGathering gathering) {
        return gatherings.findJoinSlot(store.id(), gathering.timeSlotId())
                .map(JoinSlot::maxParty)
                .orElseThrow(() -> new IllegalStateException("모임의 회차를 매장에서 찾지 못했습니다. gathering=" + gathering.id()));
    }

    private static CompanionResponse response(long gatheringId, long memberId, CompanionComposition mine,
                                              int visitorCount, int draftRevision) {
        return new CompanionResponse(gatheringId, memberId, mine.count(), 1 + mine.oneCount(),
                visitorCount, draftRevision);
    }
}
