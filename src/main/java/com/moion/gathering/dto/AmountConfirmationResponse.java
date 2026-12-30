package com.moion.gathering.dto;

// 저장된 기록의 번호. 따로 동의할 것이 없었으면 shareExclusionConsentId는 null
public record AmountConfirmationResponse(long amountConfirmationId, Long shareExclusionConsentId, int draftRevision,
                                         boolean confirmed) {
}
