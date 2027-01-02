package com.moion.gathering.service;

import com.moion.gathering.dto.StoreRequestResponse;
import com.moion.global.api.ErrorDetails.UnavailableMenu;

import java.time.LocalDateTime;
import java.util.List;

// 매장 수락 요청을 처리한 결과. 정해 둔 일곱 가지뿐이라 컨트롤러가 하나라도 빠뜨리면 컴파일되지 않는다
// 확인이 빠진 경우도 예외가 아니라 결과로 돌려준다. 예외를 던지면 방금 저장한 안내 알림까지 되돌려진다
public sealed interface StoreRequestResult {

    // 새로 접수했다
    record Created(StoreRequestResponse data) implements StoreRequestResult {
    }

    // 같은 버전으로 이미 접수했다
    record Replayed(StoreRequestResponse data) implements StoreRequestResult {
    }

    // 확인이나 동의가 빠진 사람에게 안내를 남겼다
    record Incomplete(List<Long> memberIds) implements StoreRequestResult {
    }

    // 같은 회차의 다른 모임에도 참여 중인 사람이 있다
    record Conflict(List<Long> memberIds) implements StoreRequestResult {
    }

    // 담은 뒤에 선주문할 수 없게 된 메뉴가 있다. 한 번에 고칠 수 있게 전부 담는다
    record MenusUnavailable(List<UnavailableMenu> menus) implements StoreRequestResult {
    }

    // 카드로 결제할 수 없는 금액을 내게 되는 사람이 있다. 최소 금액을 모르면 minimumChargeAmount는 null이다
    record TooLow(List<Long> memberIds, Long minimumChargeAmount) implements StoreRequestResult {
    }

    // 지금은 이 회차에 요청할 수 없다
    record WindowClosed(LocalDateTime lastRequestAt) implements StoreRequestResult {
    }
}
