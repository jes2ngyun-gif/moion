package com.moion.gathering.service;

import com.moion.gathering.domain.ConfirmationPolicy;
import com.moion.gathering.dto.CreateStoreRequest;
import com.moion.gathering.dto.StoreRequestResponse;
import com.moion.gathering.repository.CartRepository;
import com.moion.gathering.repository.CartRepository.MenuRow;
import com.moion.gathering.repository.ConfirmationRepository;
import com.moion.gathering.repository.GatheringRepository;
import com.moion.gathering.repository.GatheringRepository.LockedGathering;
import com.moion.gathering.repository.InviteLinkRepository;
import com.moion.gathering.repository.OrderSheetRepository;
import com.moion.gathering.repository.OrderSheetRepository.SheetTotals;
import com.moion.gathering.repository.ParticipationRepository;
import com.moion.gathering.repository.ParticipationRepository.CurrentMember;
import com.moion.gathering.repository.StoreRequestNoticeRepository;
import com.moion.gathering.repository.StoreRequestRepository;
import com.moion.gathering.repository.StoreRequestRepository.CreatedRow;
import com.moion.gathering.repository.StoreRequestRepository.Progress;
import com.moion.gathering.repository.StoreRequestRepository.RequestSlot;
import com.moion.gathering.service.OrderSheetDraft.Checked;
import com.moion.gathering.service.OrderSheetDraft.Payer;
import com.moion.global.api.BusinessException;
import com.moion.global.api.ErrorCode;
import com.moion.global.api.ErrorDetails.UnavailableMenu;
import com.moion.member.domain.MemberStatus;
import com.moion.member.repository.MemberRepository;
import com.moion.timeslot.config.StoreProperties;
import com.moion.timeslot.domain.RequestWindow;
import com.moion.gathering.service.OrderSheetDraft.Item;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

// 예약자의 매장 수락 요청. 주문서, 매장 요청, 손님 알림, 매장 업무함을 한 번에 저장하거나 하나도 저장하지 않는다
@Service
public class StoreRequestService {

    private static final String CONFIRM_REQUESTED = "CONFIRM_REQUESTED";
    private static final String CONFIRM_SUMMARY = "최종 확인 화면에서 내 결제 금액과 필요한 동의를 확인해 주세요.";
    private static final DateTimeFormatter SECONDS = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss");
    private static final DateTimeFormatter MICROS = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSSSSS");

    private final MemberRepository members;
    private final GatheringRepository gatherings;
    private final ParticipationRepository participations;
    private final InviteLinkRepository inviteLinks;
    private final CartRepository carts;
    private final ConfirmationRepository confirmations;
    private final StoreRequestRepository requests;
    private final OrderSheetRepository orderSheets;
    private final StoreRequestNoticeRepository notices;
    private final StoreProperties store;
    private final Clock clock;

    public StoreRequestService(MemberRepository members, GatheringRepository gatherings, ParticipationRepository participations,
                               InviteLinkRepository inviteLinks, CartRepository carts, ConfirmationRepository confirmations,
                               StoreRequestRepository requests, OrderSheetRepository orderSheets,
                               StoreRequestNoticeRepository notices, StoreProperties store, Clock clock) {
        this.members = members;
        this.gatherings = gatherings;
        this.participations = participations;
        this.inviteLinks = inviteLinks;
        this.carts = carts;
        this.confirmations = confirmations;
        this.requests = requests;
        this.orderSheets = orderSheets;
        this.notices = notices;
        this.store = store;
        this.clock = clock;
    }

    // READ_COMMITTED라야 잠금을 기다리는 동안 커밋된 편집과 확인이 다음 조회에 보인다
    // 잠그는 순서는 모임 -> 회원 -> 매장 -> 메뉴
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public StoreRequestResult request(long memberId, long gatheringId, CreateStoreRequest input) {
        // 1. 잠그기 전에 예약자인지 본다. 무관한 계정이 남의 모임을 잠그지 못하게 한다
        if (!members.existsByIdAndStatus(memberId, MemberStatus.ACTIVE)) {
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        }
        requireHost(memberId, gatheringId);

        // 2. 모임을 잠근다. 기다리는 동안 나갔거나 탈퇴했을 수 있기 때문에 다시 본다
        LockedGathering gathering = gatherings.lockById(gatheringId)
                .orElseThrow(() -> new BusinessException(ErrorCode.GATHERING_NOT_FOUND));
        if (!participations.shareActiveMember(memberId)) {
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        }
        requireHost(memberId, gatheringId);

        // 3. 같은 버전으로 이미 접수했으면 그 결과를 준다. 지금 모임 상태나 시간은 보지 않는다
        String key = CreatedRow.EVENT_TYPE + ":" + gatheringId + ":" + input.draftRevision();
        Optional<CreatedRow> created = requests.findCreated(key);
        if (created.isPresent()) {
            return new StoreRequestResult.Replayed(toResponse(requireOwn(created.get(), key, gatheringId)));
        }

        // 4. 새 요청을 받을 수 있는 상태와 명단인지 확인한다
        requireRequestable(gathering, input.draftRevision());
        List<CurrentMember> current = participations.findCurrentMembers(gatheringId);
        CurrentRoster.requireValid(current, gatheringId, gathering.timeSlotId(), gathering.hostMemberId(), memberId);
        List<Long> conflicts = participations.findConflictingMemberIds(gatheringId, gathering.timeSlotId(),
                current.stream().map(CurrentMember::memberId).toList());
        if (!conflicts.isEmpty()) {
            return new StoreRequestResult.Conflict(conflicts);
        }

        // 5. 요청할 수 있는 시간인지 보고, 그 다음 방문 인원을 본다
        RequestSlot slot = findSlot(gathering);
        RequestWindow window = new RequestWindow(slot.startsAt(), slot.openTime(), slot.closeTime());
        if (!window.isRequestableAt(LocalDateTime.now(clock))) {
            return new StoreRequestResult.WindowClosed(window.lastRequestAt());
        }
        requirePartySize(current, slot);

        // 6. 담은 메뉴의 단가를 잡아 둔다. 기다리는 동안 마감이 지났을 수 있어 시각을 다시 읽는다
        Map<Long, Integer> quantities = carts.findQuantities(gatheringId);
        if (quantities.isEmpty()) {
            throw new BusinessException(ErrorCode.EMPTY_CART);
        }
        List<MenuRow> menus = carts.lockMenus(quantities.keySet());
        LocalDateTime now = LocalDateTime.now(clock);
        if (!window.isRequestableAt(now)) {
            return new StoreRequestResult.WindowClosed(window.lastRequestAt());
        }
        // 자르기 전의 시각으로 마감을 판정하고, 저장할 때는 DB가 담을 수 있는 마이크로초까지만 남긴다
        LocalDateTime requestedAt = now.truncatedTo(ChronoUnit.MICROS);

        // 7. 주문할 수 없게 된 메뉴가 있으면 전부 알려 준다. 서버가 대신 빼면 각자 확인한 금액과 달라진다
        List<UnavailableMenu> unavailable = OrderSheetDraft.findUnavailableMenus(gatheringId, quantities, menus, store.id());
        if (!unavailable.isEmpty()) {
            return new StoreRequestResult.MenusUnavailable(unavailable);
        }

        // 8. 주문서를 계산해 모두 결제할 수 있는 금액인지 본다. 어차피 거부할 금액이면 확인하라고 안내하지 않는다
        OrderSheetDraft draft = OrderSheetDraft.calculate(gathering, current, quantities, menus, store.id());
        List<Long> tooLow = draft.ineligibleMemberIds(ConfirmationPolicy.MINIMUM_CHARGE_AMOUNT);
        if (!tooLow.isEmpty()) {
            return new StoreRequestResult.TooLow(tooLow, ConfirmationPolicy.MINIMUM_CHARGE_AMOUNT);
        }

        // 9. 전원이 이 금액을 확인했으면 접수하고, 아니면 빠진 사람에게만 알린다
        Checked checked = draft.checkConfirmations(
                confirmations.findLatest(gatheringId, gathering.draftRevision(), false));
        if (!checked.missingMemberIds().isEmpty()) {
            remindMissing(gathering, checked.missingMemberIds(), requestedAt);
            return new StoreRequestResult.Incomplete(checked.missingMemberIds());
        }

        return new StoreRequestResult.Created(issue(draft, checked.payers(), slot, key, requestedAt));
    }

    // 없는 모임과 참여하지 않은 모임은 같은 404로 답한다. 참여자이지만 예약자가 아니면 403이다
    private void requireHost(long memberId, long gatheringId) {
        long hostId = requests.findParticipantHostId(memberId, gatheringId, store.id())
                .orElseThrow(() -> new BusinessException(ErrorCode.GATHERING_NOT_FOUND));
        if (hostId != memberId) {
            throw new BusinessException(ErrorCode.NOT_GATHERING_HOST);
        }
    }

    // 다른 모임의 요청이 연결돼 있으면 보여 주지 않고 멈춘다
    private CreatedRow requireOwn(CreatedRow row, String key, long gatheringId) {
        if (!row.belongsTo(key, gatheringId, store.id())) {
            throw new IllegalStateException("접수 기록이 모임과 맞지 않습니다. gatheringId=" + gatheringId);
        }
        return row;
    }

    // 상태 -> 진행 중인 요청 -> 버전 순서로 본다. 편집할 수 없는 모임이면 버전이 틀렸다는 말은 도움이 되지 않는다
    private void requireRequestable(LockedGathering gathering, int draftRevision) {
        if (!gathering.isEditing()) {
            throw new BusinessException(ErrorCode.GATHERING_NOT_EDITABLE);
        }
        Progress progress = requests.findProgress(gathering.id());
        if (progress.hasActive()) {
            throw new BusinessException(ErrorCode.ACTIVE_REQUEST_EXISTS);
        }
        if (progress.hasValidSheet()) {
            throw new IllegalStateException("편집 중인 모임에 유효한 주문서가 남아 있습니다. gatheringId=" + gathering.id());
        }
        if (gathering.draftRevision() != draftRevision) {
            throw new BusinessException(ErrorCode.DRAFT_REVISION_MISMATCH);
        }
    }

    private RequestSlot findSlot(LockedGathering gathering) {
        RequestSlot slot = requests.findRequestSlot(store.id(), gathering.timeSlotId())
                .orElseThrow(() -> new IllegalStateException("모임의 회차를 찾지 못했습니다. gatheringId=" + gathering.id()));
        if (!slot.startsAt().isBefore(slot.endsAt()) || slot.minParty() < 1 || slot.maxParty() < slot.minParty()) {
            throw new IllegalStateException("회차나 매장 설정이 올바르지 않습니다. timeSlotId=" + gathering.timeSlotId());
        }
        return slot;
    }

    // 분담에서 뺀 동반인도 자리에 앉으므로 함께 센다
    private static void requirePartySize(List<CurrentMember> current, RequestSlot slot) {
        int visitors = 0;
        for (CurrentMember member : current) {
            visitors = Math.addExact(visitors, member.visitorCount());
        }
        if (visitors < slot.minParty() || visitors > slot.maxParty()) {
            throw new BusinessException(ErrorCode.PARTY_SIZE_OUT_OF_RANGE);
        }
    }

    // 같은 버전에서는 한 사람에게 한 번만 알린다. 예약자가 버튼을 여러 번 눌러도 알림이 쌓이지 않는다
    private void remindMissing(LockedGathering gathering, List<Long> missingMemberIds, LocalDateTime now) {
        String key = CONFIRM_REQUESTED + ":" + gathering.id() + ":" + gathering.draftRevision();
        long eventId = notices.findReminder(key, CONFIRM_REQUESTED, gathering.id())
                .orElseGet(() -> notices.insertEvent(CONFIRM_REQUESTED, key, gathering.id(), null, now));
        Set<Long> notified = notices.findNotifiedMemberIds(eventId, CONFIRM_REQUESTED);
        for (long memberId : missingMemberIds) {
            if (!notified.contains(memberId)) {
                notices.insertNotification(eventId, CONFIRM_REQUESTED, memberId, CONFIRM_SUMMARY, null, now);
            }
        }
    }

    // 주문서부터 알림까지 저장한다. 도중에 하나라도 실패하면 예외가 나가면서 전부 되돌려진다
    private StoreRequestResponse issue(OrderSheetDraft draft, List<Payer> payers, RequestSlot slot, String key,
                                       LocalDateTime requestedAt) {
        LockedGathering gathering = draft.gathering();
        long gatheringId = gathering.id();
        if (gathering.nextVersion() < 1) {
            throw new IllegalStateException("다음 주문서 번호가 올바르지 않습니다. gatheringId=" + gatheringId);
        }

        // 1. 주문서와 품목 사본, 결제자별 금액
        long sheetId = orderSheets.insertSheet(gatheringId, gathering.nextVersion(), gathering.timeSlotId(),
                draft.visitorCount(), draft.shareCount(), draft.totalAmount(), requestedAt);
        for (Item item : draft.items()) {
            orderSheets.insertItem(sheetId, item.menuId(), item.menuName(), item.unitPrice(), item.quantity(),
                    item.lineAmount());
        }
        for (Payer payer : payers) {
            orderSheets.insertPayer(sheetId, payer.memberId(), payer.shareUnits(), payer.amount(), payer.host(),
                    payer.confirmationId(), payer.consentId());
        }
        orderSheets.verifyTotals(sheetId, gatheringId, new SheetTotals(draft.totalAmount(), draft.visitorCount(),
                draft.shareCount(), draft.items().size(), draft.members().size()));

        // 2. 매장 요청. 함께 모임 편집과 초대 링크를 닫는다
        LocalDateTime deadline = RequestWindow.responseDeadlineAt(requestedAt);
        long requestId = requests.insertPending(sheetId, requestedAt, deadline);
        gatherings.lockEditingForRequest(gathering);
        inviteLinks.closeForConfirmation(gatheringId, requestedAt);

        // 3. 접수 기록, 매장 업무함, 참여자 전원의 알림
        long eventId = notices.insertEvent(CreatedRow.EVENT_TYPE, key, gatheringId, requestId, requestedAt);
        notices.insertInbox(store.id(), requestId, requestedAt);
        String summary = "매장이 60분 안에 응답할 예정입니다. 응답 기한은 " + format(deadline) + "입니다.";
        for (Payer payer : payers) {
            notices.insertNotification(eventId, CreatedRow.EVENT_TYPE, payer.memberId(), summary, deadline,
                    requestedAt);
        }

        // 4. 다시 보낸 요청과 같은 조회로 응답을 만든다. 방금 저장한 내용과 다르면 접수하지 않는다
        CreatedRow saved = requests.findCreated(key)
                .map(row -> requireOwn(row, key, gatheringId))
                .orElseThrow(() -> new IllegalStateException("접수 기록을 찾지 못했습니다. gatheringId=" + gatheringId));
        boolean same = saved.requestId() == requestId && saved.sheetId() == sheetId
                && saved.version() == gathering.nextVersion() && "PENDING".equals(saved.result())
                && saved.requestedAt().equals(requestedAt) && saved.visitorCount() == draft.visitorCount()
                && saved.totalAmount() == draft.totalAmount() && saved.timeSlotId() == gathering.timeSlotId()
                && saved.startsAt().equals(slot.startsAt()) && saved.endsAt().equals(slot.endsAt());
        if (!same) {
            throw new IllegalStateException("저장한 매장 요청이 계산과 다릅니다. gatheringId=" + gatheringId);
        }

        return toResponse(saved);
    }

    private StoreRequestResponse toResponse(CreatedRow row) {
        return new StoreRequestResponse(row.requestId(), row.sheetId(), row.version(), row.result(),
                toOffset(row.requestedAt()), toOffset(row.responseDeadline()),
                new StoreRequestResponse.TimeSlot(row.timeSlotId(), toOffset(row.startsAt()),
                        toOffset(row.endsAt())),
                row.visitorCount(), row.totalAmount());
    }

    private static String format(LocalDateTime time) {
        return time.format(time.getNano() == 0 ? SECONDS : MICROS);
    }

    // DB의 서울 현지 시각에 +09:00을 붙인다
    private OffsetDateTime toOffset(LocalDateTime local) {
        return local.atZone(clock.getZone()).toOffsetDateTime();
    }
}
