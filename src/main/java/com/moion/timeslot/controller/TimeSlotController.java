package com.moion.timeslot.controller;

import com.moion.global.api.ApiResponse;
import com.moion.global.api.InvalidInputException;
import com.moion.global.security.CurrentMemberId;
import com.moion.timeslot.dto.TimeSlotListResponse;
import com.moion.timeslot.service.TimeSlotQueryService;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class TimeSlotController {

    // 숫자 4-2-2자리 전체 일치. 앞뒤 공백·시각이 붙은 값·한 자리 월일은 여기서 거부
    private static final Pattern DATE_SHAPE = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");
    private static final String ONE_DATE = "날짜를 하나만 입력해 주세요.";
    private static final String VALID_DATE = "YYYY-MM-DD 형식의 올바른 날짜를 입력해 주세요.";

    private final TimeSlotQueryService timeSlotQueryService;

    public TimeSlotController(TimeSlotQueryService timeSlotQueryService) {
        this.timeSlotQueryService = timeSlotQueryService;
    }

    // 조회만 하므로 CSRF 헤더가 필요 없다. 회원 번호는 세션에서만 읽는다
    @GetMapping("/api/time-slots")
    public ResponseEntity<ApiResponse<TimeSlotListResponse>> timeSlots(
            @AuthenticationPrincipal String principal,
            @RequestParam MultiValueMap<String, String> params) {
        long memberId = CurrentMemberId.parse(principal);
        LocalDate date = parseDate(params.get("date"));
        TimeSlotListResponse data = timeSlotQueryService.getTimeSlots(memberId, date);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(ApiResponse.ok("예약 회차를 조회했습니다.", data));
    }

    // 값이 정확히 하나일 때만 받는다. 같은 값 두 개도 거부하고, 문자열을 자르거나 고치지 않는다
    private static LocalDate parseDate(List<String> values) {
        if (values == null || values.size() != 1 || values.get(0).isEmpty()) {
            throw new InvalidInputException("date", ONE_DATE);
        }
        String value = values.get(0);
        if (!DATE_SHAPE.matcher(value).matches()) {
            throw new InvalidInputException("date", VALID_DATE);
        }
        try {
            // ISO_LOCAL_DATE는 엄격 모드라 2026-02-29, 2028-02-30 같은 없는 날짜를 거부한다
            LocalDate date = LocalDate.parse(value, DateTimeFormatter.ISO_LOCAL_DATE);
            if (date.getYear() < 1) {
                throw new InvalidInputException("date", VALID_DATE);
            }
            return date;
        } catch (DateTimeParseException invalid) {
            throw new InvalidInputException("date", VALID_DATE);
        }
    }
}
