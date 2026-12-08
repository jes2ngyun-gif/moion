package com.moion.infra.identity;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.moion.global.api.BusinessException;
import com.moion.global.api.ErrorCode;
import com.moion.member.domain.AuthRoute;
import com.moion.member.service.IdentityAttempt;
import com.moion.member.service.IdentityVerificationProvider;
import com.moion.member.service.VerifiedIdentity;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;

// KCP 테스트 채널. 브라우저 결과를 믿지 않고 서버가 PortOne V2 단건 조회로 확인한다
// GET {baseUrl}/identity-verifications/{id}?storeId={storeId}, Authorization: PortOne {API 시크릿}
// TEST_CHANNEL로 기록하기 전에 실제로 인증에 쓰인 채널이 설정한 KCP 테스트 채널인지 대조한다
public class PortOneIdentityVerificationProvider implements IdentityVerificationProvider {

    private static final int NAME_MAX_CODE_POINTS = 50;
    private static final String CHANNEL_TYPE_TEST = "TEST";
    private static final String PG_PROVIDER_KCP = "KCP_V2";
    private static final String NOT_FOUND_TYPE = "IDENTITY_VERIFICATION_NOT_FOUND";
    private static final JsonMapper ERROR_READER = JsonMapper.builder().build();

    private final IdentityProperties.PortOne settings;
    private final RestClient restClient;

    public PortOneIdentityVerificationProvider(IdentityProperties.PortOne settings) {
        this.settings = settings;
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(settings.connectTimeout());
        requestFactory.setReadTimeout(settings.readTimeout());
        this.restClient = RestClient.builder()
                .baseUrl(settings.baseUrl())
                .requestFactory(requestFactory)
                .defaultHeader("Authorization", "PortOne " + settings.apiSecret())
                .build();
    }

    @Override
    public AuthRoute route() {
        return AuthRoute.TEST_CHANNEL;
    }

    @Override
    public String storeId() {
        return settings.storeId();
    }

    @Override
    public String channelKey() {
        return settings.channelKey();
    }

    @Override
    public VerifiedIdentity fetch(IdentityAttempt attempt) {
        PortOneIdentityVerification response = lookup(attempt.id());
        return toVerifiedIdentity(attempt.id(), response);
    }

    // 404이면서 업무 오류가 IDENTITY_VERIFICATION_NOT_FOUND일 때만 인증 건 없음(409)
    // 유형을 알 수 없는 404, 그 밖의 4xx, 5xx, 시간 초과, 응답 해석 실패는 조회 불가(503)
    private PortOneIdentityVerification lookup(String identityVerificationId) {
        try {
            PortOneIdentityVerification body = restClient.get()
                    .uri("/identity-verifications/{id}?storeId={storeId}", identityVerificationId, settings.storeId())
                    .retrieve()
                    .body(PortOneIdentityVerification.class);
            if (body == null) {
                throw new BusinessException(ErrorCode.IDENTITY_PROVIDER_UNAVAILABLE);
            }
            return body;
        } catch (HttpClientErrorException.NotFound e) {
            if (NOT_FOUND_TYPE.equals(errorTypeOf(e.getResponseBodyAsString()))) {
                throw new BusinessException(ErrorCode.IDENTITY_VERIFICATION_INVALID, e);
            }
            throw new BusinessException(ErrorCode.IDENTITY_PROVIDER_UNAVAILABLE, e);
        } catch (RestClientException e) {
            throw new BusinessException(ErrorCode.IDENTITY_PROVIDER_UNAVAILABLE, e);
        }
    }

    private String errorTypeOf(String errorBody) {
        try {
            JsonNode node = ERROR_READER.readTree(errorBody);
            return node.path("type").asString(null);
        } catch (JacksonException e) {
            return null;
        }
    }

    VerifiedIdentity toVerifiedIdentity(String requestedId, PortOneIdentityVerification response) {
        String status = response.status();
        if (!"READY".equals(status) && !"VERIFIED".equals(status) && !"FAILED".equals(status)) {
            // 상태가 없거나 알 수 없는 값이면 결과를 판단할 수 없다
            throw new BusinessException(ErrorCode.IDENTITY_PROVIDER_UNAVAILABLE);
        }
        if (!requestedId.equals(response.id()) || !"VERIFIED".equals(status)) {
            throw new BusinessException(ErrorCode.IDENTITY_VERIFICATION_INVALID);
        }
        checkChannel(response.channel());
        return toIdentity(response.verifiedCustomer());
    }

    // 다른 채널 키·다른 제공자·LIVE가 명시되면 409, 채널을 특정할 정보가 모자라면 503
    private void checkChannel(PortOneChannel channel) {
        if (channel == null) {
            throw new BusinessException(ErrorCode.IDENTITY_PROVIDER_UNAVAILABLE);
        }
        if (isMismatch(channel.type(), CHANNEL_TYPE_TEST)
                || isMismatch(channel.pgProvider(), PG_PROVIDER_KCP)
                || isMismatch(channel.key(), settings.channelKey())) {
            throw new BusinessException(ErrorCode.IDENTITY_VERIFICATION_INVALID);
        }
        if (isBlank(channel.type()) || isBlank(channel.pgProvider()) || isBlank(channel.key())) {
            throw new BusinessException(ErrorCode.IDENTITY_PROVIDER_UNAVAILABLE);
        }
    }

    // DI·이름·생년월일이 모두 유효할 때만 통과. 이름은 잘라서 저장하지 않는다
    private VerifiedIdentity toIdentity(PortOneVerifiedCustomer customer) {
        if (customer == null || isBlank(customer.di()) || isBlank(customer.name()) || isBlank(customer.birthDate())) {
            throw new BusinessException(ErrorCode.IDENTITY_VERIFICATION_INVALID);
        }
        String name = customer.name();
        if (name.codePointCount(0, name.length()) > NAME_MAX_CODE_POINTS) {
            throw new BusinessException(ErrorCode.IDENTITY_VERIFICATION_INVALID);
        }
        LocalDate birthDate;
        try {
            birthDate = LocalDate.parse(customer.birthDate());
        } catch (DateTimeParseException e) {
            throw new BusinessException(ErrorCode.IDENTITY_VERIFICATION_INVALID, e);
        }
        return new VerifiedIdentity(customer.di(), name, birthDate);
    }

    private boolean isMismatch(String actual, String expected) {
        return !isBlank(actual) && !actual.equals(expected);
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    // 응답에서 쓰는 필드만 받는다
    @JsonIgnoreProperties(ignoreUnknown = true)
    record PortOneIdentityVerification(String status, String id, PortOneChannel channel,
                                       PortOneVerifiedCustomer verifiedCustomer) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record PortOneChannel(String type, String pgProvider, String key) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record PortOneVerifiedCustomer(String di, String name, String birthDate) {
    }
}
