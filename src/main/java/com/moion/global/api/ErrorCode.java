package com.moion.global.api;

import org.springframework.http.HttpStatus;

// 공통 계약과 API 상세에 정의한 오류 코드
public enum ErrorCode {

    INVALID_INPUT(HttpStatus.BAD_REQUEST, "입력값을 확인해 주세요."),
    // 로그인 실패. 미가입·탈퇴·비밀번호 불일치를 문구 하나로만 알려 준다(어떤 이메일이 가입돼 있는지 추측하지 못하게)
    LOGIN_FAILED(HttpStatus.UNAUTHORIZED, "이메일 또는 비밀번호를 확인해 주세요."),
    // 로그인이 필요한 API를 로그인 없이 호출했다(세션 없음·만료 포함)
    AUTH_REQUIRED(HttpStatus.UNAUTHORIZED, "로그인이 필요합니다."),
    // 요청자는 확인됐지만 지금 상태에서는 할 수 없는 요청. 예: 로그인한 채로 다시 로그인·가입
    ACCESS_DENIED(HttpStatus.FORBIDDEN, "현재 상태에서는 요청할 수 없습니다."),
    CSRF_INVALID(HttpStatus.FORBIDDEN, "보안 토큰이 없거나 올바르지 않습니다. 다시 시도해 주세요."),
    IDENTITY_VERIFICATION_INVALID(HttpStatus.CONFLICT, "본인인증을 다시 진행해 주세요."),
    MEMBER_ALREADY_EXISTS(HttpStatus.CONFLICT, "이미 가입된 회원입니다. 기존 계정으로 로그인해 주세요."),
    IDENTITY_PROVIDER_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "본인인증 결과를 확인할 수 없습니다. 잠시 후 다시 시도해 주세요."),
    // 입력 형식은 맞지만 예약 가능 기간(오늘부터 30일 뒤까지) 밖의 날짜
    DATE_OUT_OF_RANGE(HttpStatus.UNPROCESSABLE_CONTENT, "오늘부터 30일 뒤까지의 날짜를 선택해 주세요."),
    // 없는 회차와 다른 매장의 회차를 구분하지 않는다
    TIME_SLOT_NOT_FOUND(HttpStatus.NOT_FOUND, "선택한 회차를 찾을 수 없습니다."),
    // 모임 생성·참여: 본인이 같은 회차의 진행 중 모임에 이미 속해 있다. details로 그 모임 ID를 알려 준다
    // 매장 수락 요청: 참여자 중 그런 사람이 있다. details로 이 모임의 회원 ID만 알려 준다
    DUPLICATE_SLOT_PARTICIPATION(HttpStatus.CONFLICT, "같은 회차에 이미 참여 중인 모임이 있습니다."),
    // 예약 가능 기간 밖이거나 회차의 마지막 요청 가능 시각이 지났다
    REQUEST_WINDOW_CLOSED(HttpStatus.UNPROCESSABLE_CONTENT, "이 회차는 지금 모임을 만들거나 참여할 수 없습니다."),
    // 없는 모임, 지금 참여 중이 아닌 모임을 구분하지 않는다. 모임이 있는지도 알려 주지 않는다
    // 종료된 모임도 같다. 매장 수락 요청만 참여 기록이 남은 예약자에게 예전 요청의 결과를 보여 준다
    GATHERING_NOT_FOUND(HttpStatus.NOT_FOUND, "모임을 찾을 수 없습니다."),
    // 틀린 토큰, 교체·폐기된 링크, 마감, 차단을 구분하지 않는다. 왜 못 쓰는지 알려 주지 않는다
    INVITE_UNAVAILABLE(HttpStatus.NOT_FOUND, "사용할 수 없는 초대 링크입니다."),
    // 유효한 링크로 왔지만 이 모임에서 내보내져 다시 들어올 수 없다
    PARTICIPATION_BLOCKED(HttpStatus.FORBIDDEN, "이 모임에는 참여할 수 없습니다."),
    // 메뉴를 확정해 인원과 메뉴를 바꿀 수 없다
    GATHERING_NOT_EDITABLE(HttpStatus.CONFLICT, "메뉴를 확정한 모임이라 변경할 수 없습니다."),
    // 동반인까지 포함한 방문 인원이 매장이 정한 예약 1건당 범위를 벗어난다
    PARTY_SIZE_OUT_OF_RANGE(HttpStatus.UNPROCESSABLE_CONTENT, "매장이 정한 예약 1건당 방문 인원을 벗어났습니다."),
    // 화면을 연 뒤 메뉴나 인원이 바뀌었다. 옛 화면의 요청으로 새 내용을 덮어쓰지 않는다
    DRAFT_REVISION_MISMATCH(HttpStatus.CONFLICT, "주문 내용이 바뀌었습니다. 최신 내용을 확인해 주세요."),
    // 없는 메뉴와 다른 매장의 메뉴를 구분하지 않는다
    MENU_NOT_FOUND(HttpStatus.NOT_FOUND, "메뉴를 찾을 수 없습니다."),
    // 주류, 판매 중지, 선주문 제외 메뉴
    MENU_NOT_PREORDERABLE(HttpStatus.UNPROCESSABLE_CONTENT, "선주문할 수 없는 메뉴입니다."),
    // 최종 확인 화면에서 본인 금액 확인에 체크하지 않았다
    CONFIRMATION_REQUIRED(HttpStatus.UNPROCESSABLE_CONTENT, "내가 낼 금액을 확인했다고 체크해 주세요."),
    // 동반인을 분담에서 빼서 더 내게 됐는데 그 내용에 동의하지 않았다
    CONSENT_REQUIRED(HttpStatus.UNPROCESSABLE_CONTENT, "동반인 분담 제외로 늘어난 금액에 동의해 주세요."),
    // 동반인의 몫은 함께 내면 1, 분담에서 빼면 0이다. 그 밖의 정수를 보냈다
    INVALID_SHARE_UNITS(HttpStatus.UNPROCESSABLE_CONTENT, "동반인의 분담 몫은 0 또는 1로 입력해 주세요."),
    // 이 모임의 참여자이지만 예약자가 아니다
    NOT_GATHERING_HOST(HttpStatus.FORBIDDEN, "예약자만 매장에 수락을 요청할 수 있습니다."),
    // 응답을 기다리는 요청이나 결제 대기·확정 예약이 이미 있다
    ACTIVE_REQUEST_EXISTS(HttpStatus.CONFLICT, "이미 진행 중인 매장 요청이나 예약이 있습니다. 모임 상세를 확인해 주세요."),
    // 지금 금액을 확인하지 않았거나 필요한 동의를 하지 않은 참여자가 있다
    CONFIRMATION_INCOMPLETE(HttpStatus.CONFLICT, "금액 확인이나 동의를 마치지 않은 참여자가 있습니다. 최종 확인 화면에서 확인해 주세요."),
    // 담은 메뉴가 하나도 없다. 0원짜리 메뉴만 담은 것과는 다르다
    EMPTY_CART(HttpStatus.UNPROCESSABLE_CONTENT, "장바구니가 비어 있습니다. 메뉴를 담은 뒤 다시 요청해 주세요."),
    // 0원이거나 결제사의 최소 금액보다 적게 내는 참여자가 있다
    PAYER_AMOUNT_TOO_LOW(HttpStatus.UNPROCESSABLE_CONTENT, "메뉴나 인원을 조정한 뒤 다시 요청해 주세요."),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "요청을 처리하지 못했습니다. 잠시 후 다시 시도해 주세요.");

    // 코드마다 HTTP 상태와 사용자에게 보여 줄 문구를 함께 둔다. 응답을 만드는 쪽은 코드 하나만 넘기면 된다
    private final HttpStatus status;
    private final String message;

    ErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getMessage() {
        return message;
    }
}
