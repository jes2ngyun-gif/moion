package com.moion.member.dto;

import com.moion.member.domain.AuthRoute;

// 본인인증창에 넘길 공개 값. MOCK이면 storeId·channelKey가 null
public record IdentityVerificationStartResponse(String identityVerificationId, AuthRoute authRoute,
                                                String storeId, String channelKey) {
}
