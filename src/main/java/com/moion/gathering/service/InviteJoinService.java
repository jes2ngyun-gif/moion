package com.moion.gathering.service;

import com.moion.global.api.DuplicateSlotParticipationException;
import java.util.Optional;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

// 초대 참여 진입점. 트랜잭션은 InviteJoinTx가 열고, 여기서는 롤백된 뒤의 중복 충돌만 정리한다
@Service
public class InviteJoinService {

    private static final int MAX_ATTEMPTS = 2;

    private final InviteJoinTx tx;
    private final ActiveSlotConflictDetector conflicts;

    public InviteJoinService(InviteJoinTx tx, ActiveSlotConflictDetector conflicts) {
        this.tx = tx;
        this.conflicts = conflicts;
    }

    // 이 메서드에는 트랜잭션이 없다. joinOnce가 예외로 끝났다면 그 트랜잭션은 이미 전부 롤백된 상태다
    public JoinResult join(long memberId, String token) {
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                return tx.joinOnce(memberId, token);
            } catch (DataAccessException e) {
                // 같은 회차 활성 참여 유일 키(participant_u2)에서 막힌 경우만 중복으로 다룬다
                // 다른 키 충돌, 잠금 시간 초과, 교착은 그대로 서버 오류로 올린다
                if (!conflicts.isActiveSlotConflict(e)) {
                    throw e;
                }
            }
            Optional<Long> other = tx.findOtherGathering(memberId, token);
            if (other.isPresent()) {
                throw new DuplicateSlotParticipationException(other.get());
            }
            // 먼저 저장한 쪽이 그 사이 나갔다면 한 번만 다시 판정한다
        }
        // 모임 ID를 추측해 알려 주지 않는다
        throw new IllegalStateException("같은 회차 참여 충돌을 확인하지 못했습니다.");
    }
}
