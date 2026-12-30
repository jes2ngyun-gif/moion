package com.moion.gathering.service;

import com.moion.gathering.domain.AmountConfirmation;
import com.moion.gathering.domain.ConfirmationPolicy;
import com.moion.gathering.domain.DraftAmounts;
import com.moion.gathering.domain.ShareExclusion;
import com.moion.gathering.dto.AmountConfirmationRequest;
import com.moion.gathering.dto.AmountConfirmationResponse;
import com.moion.gathering.repository.CartRepository;
import com.moion.gathering.repository.ConfirmationRepository;
import com.moion.gathering.repository.ConfirmationRepository.MemberConfirmation;
import com.moion.gathering.repository.GatheringRepository.LockedGathering;
import com.moion.gathering.service.EditingGatheringGuard.EditingGathering;
import com.moion.global.api.BusinessException;
import com.moion.global.api.ErrorCode;
import com.moion.timeslot.config.StoreProperties;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

// 본인이 낼 금액 확인과 분담 제외 동의를 저장한다. 모임 버전과 다른 사람의 확인은 바꾸지 않는다
@Service
public class AmountConfirmationService {

    private static final Logger log = LoggerFactory.getLogger(AmountConfirmationService.class);

    private final EditingGatheringGuard guard;
    private final CartRepository carts;
    private final ConfirmationRepository confirmations;
    private final StoreProperties store;
    private final Clock clock;

    public AmountConfirmationService(EditingGatheringGuard guard, CartRepository carts,
                                     ConfirmationRepository confirmations, StoreProperties store, Clock clock) {
        this.guard = guard;
        this.carts = carts;
        this.confirmations = confirmations;
        this.store = store;
        this.clock = clock;
    }

    // 장바구니 편집과 같은 모임 잠금을 쓴다. 금액을 확인하는 도중에 메뉴가 바뀌지 않는다
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ConfirmationResult confirm(long memberId, long gatheringId, AmountConfirmationRequest request) {
        EditingGathering editing = guard.lock(memberId, gatheringId, request.draftRevision());

        // 1. 화면에서 본 회차와 금액이 서버가 지금 계산한 값과 같아야 한다. 1원만 달라도 저장하지 않는다
        AmountConfirmation now = calculate(editing, memberId);
        if (request.timeSlotId() != now.timeSlotId() || request.amount() != now.amount()) {
            throw new BusinessException(ErrorCode.DRAFT_REVISION_MISMATCH);
        }

        // 2. 본인이 직접 체크했는지 본다. 동의가 필요 없는 사람이 보낸 동의는 쓰지 않는다
        ShareExclusion exclusion = now.agreedExclusion();
        if (!request.confirmAmount()) {
            throw new BusinessException(ErrorCode.CONFIRMATION_REQUIRED);
        }
        if (exclusion != null && !request.agreeToShareExclusion()) {
            throw new BusinessException(ErrorCode.CONSENT_REQUIRED);
        }

        // 3. 이미 유효한 확인이 있으면 새로 쓰지 않고 그 번호를 돌려준다. 확인한 시각도 그대로다
        MemberConfirmation saved = findMine(memberId, gatheringId, now.draftRevision());
        if (ConfirmationPolicy.isConfirmed(saved.latest(), now, saved.reconfirmFrom())) {
            return new ConfirmationResult(false, new AmountConfirmationResponse(saved.confirmationId(),
                    exclusion == null ? null : saved.consentId(), now.draftRevision(), true));
        }
        stopIfSavedThisRevision(saved.latest(), now, gatheringId);

        // 4. 확인과 동의를 한 트랜잭션에 저장한다. 동의 저장이 실패하면 확인도 남지 않는다
        LocalDateTime confirmedAt = LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
        long confirmationId = confirmations.insertConfirmation(gatheringId, memberId, now, confirmedAt);
        Long consentId = null;
        if (exclusion != null) {
            consentId = confirmations.insertConsent(
                    gatheringId, memberId, now.draftRevision(), exclusion, confirmedAt);
        }
        return new ConfirmationResult(true,
                new AmountConfirmationResponse(confirmationId, consentId, now.draftRevision(), true));
    }

    // 지금 장바구니를 지금 명단으로 나눠, 이 회원이 확인해야 할 내용을 만든다
    private AmountConfirmation calculate(EditingGathering editing, long memberId) {
        LockedGathering gathering = editing.gathering();
        long hostId = gathering.hostMemberId();
        lockPrices(gathering.id());
        long total = carts.currentTotal(gathering.id(), store.id());
        long amount = DraftAmounts.split(total, hostId, editing.unitsByMember()).get(memberId);
        ShareExclusion exclusion = DraftAmounts.shareExclusions(
                total, hostId, editing.visitorsByMember(), editing.unitsByMember()).get(memberId);
        return new AmountConfirmation(gathering.draftRevision(), gathering.timeSlotId(), amount,
                editing.unitsByMember().get(memberId), exclusion);
    }

    // 저장이 끝날 때까지 담긴 메뉴의 단가가 바뀌지 않게 잡아 둔다. 빈 장바구니면 잡을 메뉴가 없다
    private void lockPrices(long gatheringId) {
        Set<Long> menuIds = carts.findQuantities(gatheringId).keySet();
        if (!menuIds.isEmpty() && carts.lockMenus(menuIds).stream().anyMatch(menu -> menu.price() < 0)) {
            throw new IllegalStateException("장바구니에 단가가 음수인 메뉴가 있습니다. gatheringId=" + gatheringId);
        }
    }

    private MemberConfirmation findMine(long memberId, long gatheringId, int draftRevision) {
        return confirmations.findLatest(gatheringId, draftRevision, false).stream()
                .filter(row -> row.memberId() == memberId)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("참여자를 찾지 못했습니다. gatheringId=" + gatheringId));
    }

    // 한 버전에는 한 번만 확인할 수 있다. 같은 버전에 다른 내용이 남아 있으면 정상적인 흐름이 아니다
    // 옛 기록을 덮어쓰지 않고 멈춘다. 이미 나간 주문서가 그 기록을 근거로 삼고 있을 수 있다
    private static void stopIfSavedThisRevision(AmountConfirmation latest, AmountConfirmation now,
                                                long gatheringId) {
        if (latest == null || latest.draftRevision() != now.draftRevision()) {
            return;
        }
        if (latest.hasSameShare(now)) {
            throw new IllegalStateException("금액 확인에 필요한 동의가 없거나 다릅니다. gatheringId=" + gatheringId);
        }
        // 버전을 올리지 않고 메뉴 단가만 바꾼 경우. 다시 조회해도 풀리지 않아 로그로 알린다
        log.warn("같은 버전에 다른 금액 확인이 남아 있습니다. gatheringId={}, draftRevision={}",
                gatheringId, now.draftRevision());
        throw new BusinessException(ErrorCode.DRAFT_REVISION_MISMATCH);
    }

    // created는 이번 요청으로 새로 저장했는지
    public record ConfirmationResult(boolean created, AmountConfirmationResponse data) {
    }
}
