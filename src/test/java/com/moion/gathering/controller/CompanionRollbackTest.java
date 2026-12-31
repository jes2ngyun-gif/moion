package com.moion.gathering.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;

import com.moion.gathering.repository.ParticipationRepository;
import com.moion.gathering.support.EditingRaceTestSupport;
import com.moion.member.support.BrowserSession.Result;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

// 동반인을 저장하다 실패하는 경우. 실제 SQL을 실행한 뒤에 예외를 던져, 이미 지우고 넣은 줄까지 되돌아오는지 본다
class CompanionRollbackTest extends EditingRaceTestSupport {

    @MockitoSpyBean
    private ParticipationRepository participationRepository;

    @Test
    @DisplayName("지운 뒤 하나도 넣지 못했거나, 마지막 한 명을 넣다 실패하거나, 버전을 올리다 실패하면 모두 원래대로다")
    void restoresEverythingWhenSavingFails() {
        User host = user("bring-fail-host");
        User guest = user("bring-fail-guest");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(guest, invite.token());
        put(host, gathering, meat(20_000), 6, 2);
        bring(guest, gathering, 3, 1, 0);
        assertThat(confirmAmount(host, gathering, 4, 40_000, true).status()).isEqualTo(201);
        String before = fullState(gathering);

        failAfter(call -> jdbcTemplate.update(
                "DELETE FROM companion WHERE participant_id = ?", (Object) call.getArgument(0)));
        assertFails(guest, gathering, before);

        // 3명 중 2명까지 넣고 실패한다
        failAfter(call -> {
            jdbcTemplate.update("DELETE FROM companion WHERE participant_id = ?", (Object) call.getArgument(0));
            return jdbcTemplate.update("INSERT INTO companion (participant_id, share_units) VALUES (?, 1), (?, 1)",
                    call.getArgument(0), call.getArgument(0));
        });
        assertFails(guest, gathering, before);

        doCallRealMethod().when(participationRepository)
                .replaceCompanions(anyLong(), anyInt(), anyInt(), anyInt());
        doThrow(new IllegalStateException("버전 저장 실패")).when(gatheringRepository)
                .updateDraftRevision(anyLong(), anyInt(), anyInt());
        assertFails(guest, gathering, before);

        // 장애가 풀리면 같은 요청으로 저장된다
        doCallRealMethod().when(gatheringRepository).updateDraftRevision(anyLong(), anyInt(), anyInt());
        assertThat(bring(guest, gathering, 4, 1, 1, 1).status()).isEqualTo(200);
        assertThat(companions(gathering, guest)).hasSize(3);
        assertThat(revision(gathering)).isEqualTo(5);
    }

    // 요청과 같은 트랜잭션에서 sql을 실제로 실행한 다음 실패시킨다
    private void failAfter(Answer<?> sql) {
        doAnswer(call -> {
            sql.answer(call);
            throw new IllegalStateException("동반인 저장 실패");
        }).when(participationRepository).replaceCompanions(anyLong(), anyInt(), anyInt(), anyInt());
    }

    private void assertFails(User guest, long gatheringId, String before) {
        Result failed = bring(guest, gatheringId, 4, 1, 1, 1);
        assertError(failed, 500, "INTERNAL_ERROR");
        assertThat(failed.body().toString()).doesNotContain("companion", "DELETE", "INSERT");
        assertThat(fullState(gatheringId)).isEqualTo(before);
    }
}
