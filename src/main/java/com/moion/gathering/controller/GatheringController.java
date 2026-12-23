package com.moion.gathering.controller;

import com.moion.gathering.dto.GatheringCreateResponse;
import com.moion.gathering.dto.GatheringDetailResponse;
import com.moion.gathering.service.GatheringCreateService;
import com.moion.gathering.service.GatheringDetailService;
import com.moion.global.api.ApiResponse;
import com.moion.global.api.InvalidInputException;
import com.moion.global.security.CurrentMemberId;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
public class GatheringController {

    private static final String SLOT_FIELD = "timeSlotId";
    private static final String SLOT_REQUIRED = "회차를 선택해 주세요.";
    private static final String SLOT_INVALID = "올바른 회차 번호를 입력해 주세요.";
    private static final String SLOT_ONLY = "회차 번호 외의 값은 보낼 수 없습니다.";
    private static final String ID_INVALID = "올바른 모임 번호를 입력해 주세요.";

    private final GatheringCreateService gatheringCreateService;
    private final GatheringDetailService gatheringDetailService;

    public GatheringController(GatheringCreateService gatheringCreateService,
                               GatheringDetailService gatheringDetailService) {
        this.gatheringCreateService = gatheringCreateService;
        this.gatheringDetailService = gatheringDetailService;
    }
    // 예약자는 세션의 회원이다. 본문으로 회원 번호를 받지 않는다
    @PostMapping("/api/gatherings")
    public ResponseEntity<ApiResponse<GatheringCreateResponse>> create(
            @AuthenticationPrincipal String principal,
            @RequestBody JsonNode body) {
        long memberId = CurrentMemberId.parse(principal);
        long timeSlotId = parseTimeSlotId(body);
        GatheringCreateResponse data = gatheringCreateService.create(memberId, timeSlotId);
        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .body(ApiResponse.ok("모임을 만들었습니다.", data));
    }

    // 현재 참여자만 볼 수 있다. 조회만 하므로 CSRF 헤더가 필요 없다
    @GetMapping("/api/gatherings/{gatheringId}")
    public ResponseEntity<ApiResponse<GatheringDetailResponse>> detail(
            @AuthenticationPrincipal String principal,
            @PathVariable String gatheringId) {
        long memberId = CurrentMemberId.parse(principal);
        GatheringDetailResponse data = gatheringDetailService.getDetail(memberId, parseGatheringId(gatheringId));
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(ApiResponse.ok("모임을 조회했습니다.", data));
    }

    // 경로의 번호는 1 이상의 Long만 받는다. 문자열로 받아 "+1", "01", "1.0"을 숫자로 바꿔 주지 않는다
    private static long parseGatheringId(String value) {
        if (!value.matches("[1-9][0-9]{0,18}")) {
            throw new InvalidInputException("gatheringId", ID_INVALID);
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException overflow) {
            throw new InvalidInputException("gatheringId", ID_INVALID);
        }
    }

    // 객체인지 -> 추가 필드 -> 누락·null -> 정수·Long 범위·양수 순서로 본다
    // "5" 같은 문자열 숫자나 5.0 같은 실수를 정수로 바꿔 받지 않는다
    private static long parseTimeSlotId(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw new InvalidInputException(SLOT_FIELD, SLOT_ONLY);
        }
        for (String name : body.propertyNames()) {
            if (!SLOT_FIELD.equals(name)) {
                throw new InvalidInputException(name, SLOT_ONLY);
            }
        }
        JsonNode value = body.get(SLOT_FIELD);
        if (value == null || value.isNull()) {
            throw new InvalidInputException(SLOT_FIELD, SLOT_REQUIRED);
        }
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() <= 0) {
            throw new InvalidInputException(SLOT_FIELD, SLOT_INVALID);
        }
        return value.longValue();
    }
}
