package com.moion.member.dto;

import java.util.List;

// 내 정보 화면에서 사용할 필드만 선언한다. 엔티티나 인증 객체를 그대로 직렬화하지 않는다.
public record MyInfoResponse(
        long memberId,
        String email,
        String name,
        boolean identityVerified,
        List<ActiveGathering> activeGatherings,
        List<StaffStore> staffStores
) {
    public MyInfoResponse {
        // 조회 시점의 목록을 고정한다. 조회 결과가 0건이면 빈 배열로 응답한다.
        activeGatherings = List.copyOf(activeGatherings);
        staffStores = List.copyOf(staffStores);
    }

    // 모임 생성 응답을 놓쳐도 모임과 현재 회차를 다시 찾을 수 있다.
    public record ActiveGathering(long gatheringId, long timeSlotId) {
    }

    // 매장 업무함에서 선택할 매장 번호. 직원 권한 부여 이력 번호와 구분한다.
    public record StaffStore(long storeId) {
    }

    @Override
    public String toString() {
        return "MyInfoResponse[redacted]";
    }
}
