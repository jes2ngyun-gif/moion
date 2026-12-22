package com.moion.gathering.service;

import com.moion.gathering.dto.GatheringCreateResponse;
import com.moion.gathering.dto.InviteLinkResponse;
import com.moion.gathering.repository.GatheringRepository;
import com.moion.gathering.repository.GatheringRepository.SlotRow;
import com.moion.gathering.repository.InviteLinkRepository;
import com.moion.gathering.repository.ParticipationRepository;
import com.moion.global.api.BusinessException;
import com.moion.global.api.DuplicateSlotParticipationException;
import com.moion.global.api.ErrorCode;
import com.moion.timeslot.config.StoreProperties;
import com.moion.timeslot.domain.RequestWindow;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

// 모임 생성의 트랜잭션 한 번. 호출하는 쪽(GatheringCreateService)과 다른 빈이어야 트랜잭션이 적용된다
@Component
public class GatheringCreateTx {

    private final GatheringRepository gatherings;
    private final ParticipationRepository participations;
    private final InviteLinkRepository inviteLinks;
    private final InviteTokenGenerator tokens;
    private final InviteLinkUrlFactory urls;
    private final StoreProperties store;
    private final Clock clock;

    public GatheringCreateTx(GatheringRepository gatherings, ParticipationRepository participations,
                             InviteLinkRepository inviteLinks, InviteTokenGenerator tokens,
                             InviteLinkUrlFactory urls, StoreProperties store, Clock clock) {
        this.gatherings = gatherings;
        this.participations = participations;
        this.inviteLinks = inviteLinks;
        this.tokens = tokens;
        this.urls = urls;
        this.store = store;
        this.clock = clock;
    }

    // 모임·예약자 참여·최초 링크 3건을 함께 저장한다. 하나라도 실패하면 3건 모두 남지 않는다
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public GatheringCreateResponse createOnce(long memberId, long slotId) {
        // 1. 본인의 활성 회원 행을 잠근다. 같은 회원의 동시 생성은 여기서 순서가 정해진다
        if (!participations.lockActiveMember(memberId)) {
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        }

        // 2. 설정 매장과 지정 회차. 다른 매장의 회차도 없는 회차와 같은 404다
        SlotRow slot = gatherings.findSlotForStore(store.id(), slotId)
                .orElseThrow(() -> new IllegalStateException("설정한 매장이 없습니다. storeId=" + store.id()));
        if (slot.timeSlotId() == null) {
            throw new BusinessException(ErrorCode.TIME_SLOT_NOT_FOUND);
        }
        RequestWindow.validateHours(slot.openTime(), slot.closeTime());

        // 3, 같은 회차에 이미 참여 중이면 그 모임을 알려 준다
        //    생성 응답을 놓친 뒤 마감이 지나 다시 눌러도 기존 모임을 찾을 수 있게 마감 검가보다 먼저 한다
        Optional<Long> existing = participations.findActiveGatheringId(memberId, slotId);
        if (existing.isPresent()) {
            throw new DuplicateSlotParticipationException(existing.get());
        }

        // 4. 잠금과 조회가 끝난 뒤 시각을 한 번 읽는다. 지금 영업 중인지와 좌석은 보지 않는다(매장 수락 요청 때 본다)
        LocalDateTime now = LocalDateTime.now(clock);
        RequestWindow window = new RequestWindow(slot.startsAt(), slot.openTime(), slot.closeTime());
        boolean inRange = RequestWindow.isDateInRange(slot.startsAt().toLocalDate(), now.toLocalDate());
        boolean pastDeadline = now.isAfter(window.lastRequestAt());
        if (!inRange || pastDeadline) {
            throw new BusinessException(ErrorCode.REQUEST_WINDOW_CLOSED);
        }

        // 5. 마감 비교는 원래 정밀도로 하고, 저장값만 DATETIME(6)에 맞춰 마이크로초로 자른다
        LocalDateTime savedAt = now.truncatedTo(ChronoUnit.MICROS);
        long gatheringId = gatherings.insertGathering(memberId, slotId, savedAt);
        participations.insertJoined(gatheringId, memberId, slotId, savedAt);
        String token = tokens.generate();
        inviteLinks.insertFirstLink(gatheringId, token, savedAt);

        return new GatheringCreateResponse(gatheringId, memberId, slotId, "EDITING", 1,
                new InviteLinkResponse(1, urls.urlOf(token)));
    }

    // 롤백된 뒤 새 읽기 트랜잭션에서 본인의 같은 회차 모임을 다시 찾는다
    @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
    public Optional<Long> findConflict(long memberId, long slotId) {
        return participations.findActiveGatheringId(memberId, slotId);
    }
}
