package com.moion.global.api;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import tools.jackson.core.JacksonException;

// 컨트롤러에서 올라온 예외를 공통 오류 JSON으로 바꾼다
// CSRF 실패는 필터 단계라 여기까지 오지 않는다(ApiSecurityErrorHandler 담당)
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    private final Clock clock;

    public ApiExceptionHandler(Clock clock) {
        this.clock = clock;
    }

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiErrorResponse> handleBusiness(BusinessException e) {
        return respond(e.getErrorCode(), List.of());
    }

    // 같은 회차 중복 참여만 details에 본인의 기존 모임 ID를 싣는다
    @ExceptionHandler(DuplicateSlotParticipationException.class)
    public ResponseEntity<ApiErrorResponse> handleDuplicateSlot(DuplicateSlotParticipationException e) {
        ErrorCode errorCode = ErrorCode.DUPLICATE_SLOT_PARTICIPATION;
        ApiErrorResponse body = ApiErrorResponse.slotConflict(
                errorCode, e.getConflictingGatheringId(), OffsetDateTime.now(clock));
        return ResponseEntity.status(errorCode.getStatus()).body(body);
    }

    @ExceptionHandler(InvalidInputException.class)
    public ResponseEntity<ApiErrorResponse> handleInvalidInput(InvalidInputException e) {
        return respond(ErrorCode.INVALID_INPUT, List.of(new FieldErrorItem(e.getField(), e.getReason())));
    }

    // @Valid 검증 실패
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleNotValid(MethodArgumentNotValidException e) {
        List<FieldErrorItem> errors = new ArrayList<>();
        for (FieldError fieldError : e.getBindingResult().getFieldErrors()) {
            errors.add(new FieldErrorItem(fieldError.getField(), fieldError.getDefaultMessage()));
        }
        return respond(ErrorCode.INVALID_INPUT, errors);
    }

    // JSON 형식 오류, 문자열 필드에 숫자를 보낸 경우
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiErrorResponse> handleNotReadable(HttpMessageNotReadableException e) {
        List<FieldErrorItem> errors = new ArrayList<>();
        if (e.getCause() instanceof JacksonException jacksonException) {
            String field = jacksonException.getPathReference();
            List<JacksonException.Reference> path = jacksonException.getPath();
            if (!path.isEmpty() && path.get(path.size() - 1).getPropertyName() != null) {
                field = path.get(path.size() - 1).getPropertyName();
            }
            errors.add(new FieldErrorItem(field, "문자열이어야 합니다."));
        }
        return respond(ErrorCode.INVALID_INPUT, errors);
    }

    // Spring MVC가 판정한 클라이언트 오류(예: 지원하지 않는 Content-Type 415)는 그 상태를 그대로 쓴다
    // 그 밖의 예상하지 못한 오류만 500. 원문은 로그에만 남기고 응답에는 넣지 않는다
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiErrorResponse> handleUnexpected(Exception e) {
        if (e instanceof ErrorResponse errorResponse && errorResponse.getStatusCode().is4xxClientError()) {
            return respond(errorResponse.getStatusCode(), ErrorCode.INVALID_INPUT, List.of());
        }
        log.error("처리하지 못한 오류", e);
        return respond(ErrorCode.INTERNAL_ERROR, List.of());
    }

    private ResponseEntity<ApiErrorResponse> respond(ErrorCode errorCode, List<FieldErrorItem> errors) {
        return respond(errorCode.getStatus(), errorCode, errors);
    }

    private ResponseEntity<ApiErrorResponse> respond(HttpStatusCode status, ErrorCode errorCode,
                                                     List<FieldErrorItem> errors) {
        ApiErrorResponse body = ApiErrorResponse.of(errorCode, errors, OffsetDateTime.now(clock));
        return ResponseEntity.status(status).body(body);
    }
}
