package com.moion.gathering.dto;

import java.time.OffsetDateTime;

// 초대 링크 미리보기. 참여를 결정하는 데 필요한 6개만 담는다. 이름·명단·금액은 넣지 않는다
// canJoin은 조회한 순간의 안내다. 참여 요청에서 다시 검사한다
public record InvitePreviewResponse(
        long gatheringId,
        long timeSlotId,
        OffsetDateTime startsAt,
        int visitorCount,
        boolean canJoin,
        OffsetDateTime lastRequestAt
) {
}
