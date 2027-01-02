package com.moion.gathering.controller;

import com.moion.gathering.dto.CreateStoreRequest;
import com.moion.gathering.service.StoreRequestResult;
import com.moion.gathering.service.StoreRequestService;
import com.moion.global.api.ApiErrorResponse;
import com.moion.global.api.ApiResponse;
import com.moion.global.api.ErrorCode;
import com.moion.global.api.ErrorDetails;
import com.moion.global.security.CurrentMemberId;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;

// 예약자가 최종 확인 화면에서 매장에 수락을 요청한다
@RestController
public class StoreRequestController {

    private static final String CONFLICT_MESSAGE = "같은 회차의 다른 모임에 참여 중인 사람이 있습니다.";
    private static final String MENU_MESSAGE = "선주문할 수 없는 메뉴가 있습니다. 장바구니에서 해당 메뉴를 확인해 주세요.";
    private static final String WINDOW_MESSAGE =
            "지금은 이 회차에 수락을 요청할 수 없습니다. 마지막 요청 가능 시각을 확인해 주세요.";

    private final StoreRequestService storeRequestService;
    private final Clock clock;

    public StoreRequestController(StoreRequestService storeRequestService, Clock clock) {
        this.storeRequestService = storeRequestService;
        this.clock = clock;
    }

    // 서비스의 트랜잭션이 끝난 뒤에 결과를 HTTP 응답으로 바꾼다. 409로 답해도 확인 요청 알림은 이미 저장되어 있다
    @PostMapping("/api/gatherings/{gatheringId}/store-requests")
    public ResponseEntity<?> create(@AuthenticationPrincipal String principal,
                                    @PathVariable String gatheringId,
                                    @RequestBody JsonNode body) {
        long memberId = CurrentMemberId.parse(principal);
        long gathering = PathId.gathering(gatheringId);
        StoreRequestResult result = storeRequestService.request(memberId, gathering, CreateStoreRequest.from(body));
        return switch (result) {
            case StoreRequestResult.Created created -> respond(HttpStatus.CREATED,
                    ApiResponse.success("STORE_REQUEST_CREATED", "매장에 수락을 요청했습니다.", created.data()));
            case StoreRequestResult.Replayed replayed -> respond(HttpStatus.OK,
                    ApiResponse.success("STORE_REQUEST_ALREADY_CREATED", "이미 접수한 매장 수락 요청입니다.", replayed.data()));
            case StoreRequestResult.Incomplete incomplete -> respond(ErrorCode.CONFIRMATION_INCOMPLETE.getStatus(),
                    ApiErrorResponse.of(ErrorCode.CONFIRMATION_INCOMPLETE, List.of(), now()));
            case StoreRequestResult.Conflict conflict -> error(ErrorCode.DUPLICATE_SLOT_PARTICIPATION,
                    CONFLICT_MESSAGE, new ErrorDetails.ConflictingMembers(conflict.memberIds()));
            case StoreRequestResult.MenusUnavailable unavailable -> error(ErrorCode.MENU_NOT_PREORDERABLE,
                    MENU_MESSAGE, new ErrorDetails.UnavailableMenus(unavailable.menus()));
            case StoreRequestResult.TooLow tooLow -> error(ErrorCode.PAYER_AMOUNT_TOO_LOW,
                    ErrorCode.PAYER_AMOUNT_TOO_LOW.getMessage(),
                    new ErrorDetails.PayerAmounts(tooLow.memberIds(), tooLow.minimumChargeAmount()));
            case StoreRequestResult.WindowClosed closed -> error(ErrorCode.REQUEST_WINDOW_CLOSED, WINDOW_MESSAGE,
                    new ErrorDetails.RequestWindowEnd(
                            closed.lastRequestAt().atZone(clock.getZone()).toOffsetDateTime()));
        };
    }

    private ResponseEntity<?> error(ErrorCode errorCode, String message, ErrorDetails details) {
        return respond(errorCode.getStatus(), ApiErrorResponse.withDetails(errorCode, message, details, now()));
    }

    private static ResponseEntity<?> respond(HttpStatus status, Object body) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);
    }

    private OffsetDateTime now() {
        return OffsetDateTime.now(clock);
    }
}
