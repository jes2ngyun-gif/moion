package com.moion.gathering.service;

import com.moion.gathering.dto.InvitePreviewResponse;
import com.moion.gathering.repository.InviteLinkRepository;
import com.moion.gathering.repository.InviteLinkRepository.OpenInvite;
import com.moion.gathering.repository.ParticipationRepository;
import com.moion.global.api.BusinessException;
import com.moion.global.api.ErrorCode;
import com.moion.member.domain.MemberStatus;
import com.moion.member.repository.MemberRepository;
import com.moion.timeslot.config.StoreProperties;
import com.moion.timeslot.domain.RequestWindow;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InvitePreviewService {

    private final MemberRepository members;
    private final InviteLinkRepository inviteLinks;
    private final ParticipationRepository participations;
    private final StoreProperties store;
    private final Clock clock;

    public InvitePreviewService(MemberRepository members, InviteLinkRepository inviteLinks,
                                ParticipationRepository participations, StoreProperties store, Clock clock) {
        this.members = members;
        this.inviteLinks = inviteLinks;
        this.participations = participations;
        this.store = store;
        this.clock = clock;
    }

    // 링크를 열어 보기만 한다. 참여·알림·조회 기록을 남기지 않는다
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public InvitePreviewResponse preview(long memberId, String token) {
        LocalDateTime now = LocalDateTime.now(clock);

        if (!members.existsByIdAndStatus(memberId, MemberStatus.ACTIVE)) {
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        }
        if (!InviteTokenGenerator.hasIssuedFormat(token)) {
            throw new BusinessException(ErrorCode.INVITE_UNAVAILABLE);
        }
        OpenInvite invite = inviteLinks.findOpenInvite(token, memberId, store.id())
                .orElseThrow(() -> new BusinessException(ErrorCode.INVITE_UNAVAILABLE));

        // 참여 마감은 회차의 마지막 요청 가능 시각 정각까지다. 지금 영업 중인지는 보지 않는다
        RequestWindow window = new RequestWindow(invite.startsAt(), invite.openTime(), invite.closeTime());
        if (now.isAfter(window.lastRequestAt())) {
            throw new BusinessException(ErrorCode.INVITE_UNAVAILABLE);
        }

        int visitorCount = participations.countCurrent(invite.gatheringId()).visitorCount();
        // 이 모임이든 다른 모임이든 같은 회차에 이미 참여 중이면 새로 참여할 수 없다
        boolean alreadyInSlot = participations.findActiveGatheringId(memberId, invite.timeSlotId()).isPresent();
        // 지금 한 명이 더 들어올 수 있는지. 남은 좌석은 매장이 수락할 때 본다
        boolean canJoin = !alreadyInSlot && visitorCount < invite.maxParty();

        return new InvitePreviewResponse(invite.gatheringId(), invite.timeSlotId(), toOffset(invite.startsAt()),
                visitorCount, canJoin, toOffset(window.lastRequestAt()));
    }

    private OffsetDateTime toOffset(LocalDateTime local) {
        return local.atZone(clock.getZone()).toOffsetDateTime();
    }
}
