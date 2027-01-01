package com.moion.global.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.OffsetDateTime;
import java.util.List;

// 오류 응답의 details에 담을 수 있는 내용. 정해 둔 종류만 담는다
public sealed interface ErrorDetails permits SlotConflictDetails, ErrorDetails.ConflictingMembers,
        ErrorDetails.PayerAmounts, ErrorDetails.RequestWindowEnd, ErrorDetails.UnavailableMenus {

    // 같은 회차의 다른 모임에도 참여 중인 이 모임의 참여자. 어느 모임인지는 담지 않는다
    record ConflictingMembers(List<Long> conflictingMemberIds) implements ErrorDetails {
    }

    // 카드로 결제할 수 없는 금액을 내게 되는 참여자. 최소 금액을 아직 모르면 null이 그대로 나간다
    record PayerAmounts(List<Long> ineligibleMemberIds,
                        @JsonInclude(JsonInclude.Include.ALWAYS) Long minimumChargeAmount) implements ErrorDetails {
    }

    // 이 회차에 수락을 요청할 수 있는 마지막 시각
    record RequestWindowEnd(OffsetDateTime lastRequestAt) implements ErrorDetails {
    }

    // 담은 뒤에 선주문할 수 없게 된 메뉴 전부
    record UnavailableMenus(List<UnavailableMenu> unavailableMenus) implements ErrorDetails {
    }

    // 모임 상세의 메뉴 목록에서는 빠진 메뉴라 번호만으로는 화면에 이름을 보여 줄 수 없다. 이름도 함께 준다
    record UnavailableMenu(long menuId, String name) {
    }
}
