package com.moion.gathering.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.moion.gathering.dto.InvitePreviewResponse;
import com.moion.gathering.repository.InviteLinkRepository;
import com.moion.gathering.repository.InviteLinkRepository.OpenInvite;
import com.moion.gathering.repository.ParticipationRepository;
import com.moion.gathering.repository.ParticipationRepository.Headcount;
import com.moion.global.api.BusinessException;
import com.moion.global.api.ErrorCode;
import com.moion.member.domain.MemberStatus;
import com.moion.member.repository.MemberRepository;
import com.moion.member.supprot.MutableClock;
import com.moion.timeslot.config.StoreProperties;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// DB 없이 거부 순서, 마감 경계, 참여 가능 판정을 본다
class InvitePreviewServiceTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDate DAY = LocalDate.of(2026, 12, 20);
    private static final long STORE = 900001;
    private static final long ME = 43;
    private static final long GATHERING = 10;
    private static final long SLOT = 5;
    private static final String TOKEN = new InviteTokenGenerator().generate();

    private final MemberRepository members = mock(MemberRepository.class);
    private final InviteLinkRepository inviteLinks = mock(InviteLinkRepository.class);
    private final ParticipationRepository participations = mock(ParticipationRepository.class);
    private final MutableClock clock = new MutableClock(DAY.atTime(16, 0).atZone(SEOUL).toInstant(), SEOUL);
    private final InvitePreviewService service = new InvitePreviewService(members, inviteLinks, participations,
            new StoreProperties(STORE), clock);

    @BeforeEach
    void prepare() {
        when(members.existsByIdAndStatus(ME, MemberStatus.ACTIVE)).thenReturn(true);
        when(participations.findActiveGatheringId(ME, SLOT)).thenReturn(Optional.empty());
        visitors(5);
        slotAt(DAY.atTime(19, 0));
    }

    @Test
    @DisplayName("활성 회원이 아니면 링크를 찾아보지 않고 401이다")
    void rejectsInactiveMemberFirst() {
        when(members.existsByIdAndStatus(ME, MemberStatus.ACTIVE)).thenReturn(false);

        assertRejected(TOKEN, ErrorCode.AUTH_REQUIRED);
        verifyNoInteractions(inviteLinks, participations);
    }

    @Test
    @DisplayName("발급 형식이 아닌 토큰은 고쳐서 찾아보지 않고 바로 404다")
    void rejectsMalformedTokenWithoutQuery() {
        for (String malformed : new String[] {"", "short", TOKEN + "a", TOKEN.substring(1), " " + TOKEN,
                TOKEN.substring(1) + "=", TOKEN.substring(1) + "가"}) {
            assertRejected(malformed, ErrorCode.INVITE_UNAVAILABLE);
        }
        verifyNoInteractions(inviteLinks, participations);
    }

    @Test
    @DisplayName("열어 볼 수 없는 링크는 404이고 인원을 세지 않는다")
    void stopsWhenInviteIsNotOpen() {
        when(inviteLinks.findOpenInvite(TOKEN, ME, STORE)).thenReturn(Optional.empty());

        assertRejected(TOKEN, ErrorCode.INVITE_UNAVAILABLE);
        verifyNoInteractions(participations);
    }

    @Test
    @DisplayName("19시 회차는 17:00, 낮 12시 회차는 전날 22:00 정각까지 보이고 1마이크로초 뒤에는 404다")
    void closesAtLastRequestTime() {
        at(DAY.atTime(17, 0));
        InvitePreviewResponse evening = service.preview(ME, TOKEN);
        assertThat(evening.startsAt()).isEqualTo(OffsetDateTime.parse("2026-12-20T19:00:00+09:00"));
        assertThat(evening.lastRequestAt()).isEqualTo(OffsetDateTime.parse("2026-12-20T17:00:00+09:00"));
        at(DAY.atTime(17, 0).plusNanos(1_000));
        assertRejected(TOKEN, ErrorCode.INVITE_UNAVAILABLE);

        slotAt(DAY.atTime(12, 0));
        at(DAY.minusDays(1).atTime(22, 0));
        assertThat(service.preview(ME, TOKEN).lastRequestAt())
                .isEqualTo(OffsetDateTime.parse("2026-12-19T22:00:00+09:00"));
        at(DAY.minusDays(1).atTime(22, 0).plusNanos(1_000));
        assertRejected(TOKEN, ErrorCode.INVITE_UNAVAILABLE);
    }

    @Test
    @DisplayName("최대 8명 매장에서 7명이면 참여할 수 있고 8명이면 볼 수만 있다")
    void allowsUntilPartyIsFull() {
        visitors(7);
        assertThat(service.preview(ME, TOKEN).canJoin()).isTrue();

        visitors(8);
        InvitePreviewResponse full = service.preview(ME, TOKEN);
        assertThat(full.canJoin()).isFalse();
        assertThat(full.visitorCount()).isEqualTo(8);
    }

    @Test
    @DisplayName("이 모임이든 다른 모임이든 같은 회차에 이미 참여 중이면 볼 수만 있다")
    void disallowsWhenAlreadyInSlot() {
        for (long current : new long[] {GATHERING, 99}) {
            when(participations.findActiveGatheringId(ME, SLOT)).thenReturn(Optional.of(current));
            assertThat(service.preview(ME, TOKEN).canJoin()).isFalse();
        }
    }

    private void assertRejected(String token, ErrorCode expected) {
        assertThatThrownBy(() -> service.preview(ME, token))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }

    // 영업 11:00~23:00, 1건당 최대 8명
    private void slotAt(LocalDateTime startsAt) {
        when(inviteLinks.findOpenInvite(TOKEN, ME, STORE)).thenReturn(Optional.of(new OpenInvite(
                GATHERING, SLOT, startsAt, LocalTime.of(11, 0), LocalTime.of(23, 0), 8)));
    }

    private void visitors(int count) {
        when(participations.countCurrent(GATHERING)).thenReturn(new Headcount(count, count));
    }

    private void at(LocalDateTime seoulTime) {
        clock.set(seoulTime.atZone(SEOUL).toInstant());
    }
}
