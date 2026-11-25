package com.moion.infra.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moion.global.api.BusinessException;
import com.moion.global.api.ErrorCode;
import com.moion.member.domain.AuthRoute;
import com.moion.member.service.IdentityAttempt;
import com.moion.member.service.VerifiedIdentity;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// 실제 HTTP로 로컬 서버에 요청해 경로·인증 헤더·응답 해석·오류 매핑을 확인한다
class PortOneIdentityVerificationProviderTest {

    private static final String ID = "0123456789abcdef0123456789abcdef";

    private HttpServer server;
    private final AtomicReference<String> requestUri = new AtomicReference<>();
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private volatile int responseStatus;
    private volatile String responseBody;
    private volatile long delayMillis;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requestUri.set(exchange.getRequestURI().toString());
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            sleep(delayMillis);
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(responseStatus, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        delayMillis = 0;
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    @DisplayName("상점 ID를 쿼리로, API 시크릿을 PortOne 인증 헤더로 보내고 VERIFIED 응답을 본인 정보로 바꾼다")
    void readsVerifiedCustomer() {
        respond(200, verified("di-value", "최모이", "1993-05-17"));

        VerifiedIdentity identity = provider().fetch(attempt());

        assertThat(requestUri.get()).isEqualTo("/identity-verifications/" + ID + "?storeId=store-test");
        assertThat(authorization.get()).isEqualTo("PortOne secret-test");
        assertThat(identity).isEqualTo(new VerifiedIdentity("di-value", "최모이", LocalDate.of(1993, 5, 17)));
    }

    @Test
    @DisplayName("READY·FAILED·ID 불일치, 404 IDENTITY_VERIFICATION_NOT_FOUND는 409 IDENTITY_VERIFICATION_INVALID")
    void rejectsNotVerified() {
        respond(200, "{\"status\":\"READY\",\"id\":\"" + ID + "\"}");
        assertError(ErrorCode.IDENTITY_VERIFICATION_INVALID);

        respond(200, "{\"status\":\"FAILED\",\"id\":\"" + ID + "\"}");
        assertError(ErrorCode.IDENTITY_VERIFICATION_INVALID);

        respond(404, "{\"type\":\"IDENTITY_VERIFICATION_NOT_FOUND\",\"message\":\"not found\"}");
        assertError(ErrorCode.IDENTITY_VERIFICATION_INVALID);

        respond(200, verified("di-value", "최모이", "1993-05-17").replace(ID, "other-id"));
        assertError(ErrorCode.IDENTITY_VERIFICATION_INVALID);
    }

    @Test
    @DisplayName("다른 채널 키·다른 제공자·LIVE 채널이 명시되면 409, 채널 정보가 모자라면 503")
    void checksChannelUsedForVerification() {
        respond(200, verifiedWithChannel("{\"type\":\"TEST\",\"pgProvider\":\"KCP_V2\",\"key\":\"other-channel\"}"));
        assertError(ErrorCode.IDENTITY_VERIFICATION_INVALID);

        respond(200, verifiedWithChannel("{\"type\":\"TEST\",\"pgProvider\":\"DANAL\",\"key\":\"channel-test\"}"));
        assertError(ErrorCode.IDENTITY_VERIFICATION_INVALID);

        respond(200, verifiedWithChannel("{\"type\":\"LIVE\",\"pgProvider\":\"KCP_V2\",\"key\":\"channel-test\"}"));
        assertError(ErrorCode.IDENTITY_VERIFICATION_INVALID);

        respond(200, verifiedWithChannel("null"));
        assertError(ErrorCode.IDENTITY_PROVIDER_UNAVAILABLE);

        respond(200, verifiedWithChannel("{\"type\":\"TEST\",\"pgProvider\":\"KCP_V2\"}"));
        assertError(ErrorCode.IDENTITY_PROVIDER_UNAVAILABLE);
    }

    @Test
    @DisplayName("상태가 없거나 알 수 없는 값이면 503")
    void rejectsUnknownStatus() {
        respond(200, "{\"id\":\"" + ID + "\"}");
        assertError(ErrorCode.IDENTITY_PROVIDER_UNAVAILABLE);

        respond(200, "{\"status\":\"PENDING\",\"id\":\"" + ID + "\"}");
        assertError(ErrorCode.IDENTITY_PROVIDER_UNAVAILABLE);
    }

    @Test
    @DisplayName("VERIFIED여도 DI·이름·생년월일이 비었거나 날짜가 잘못됐거나 이름이 50글자를 넘으면 409")
    void rejectsMissingCustomerValues() {
        String[] invalidBodies = {
                verified(null, "최모이", "1993-05-17"),
                verified("di-value", null, "1993-05-17"),
                verified("di-value", "최모이", null),
                verified("di-value", "최모이", "1993-02-30"),
                verified("di-value", "😀".repeat(51), "1993-05-17"),
                verifiedWithoutCustomer()
        };
        for (String body : invalidBodies) {
            respond(200, body);
            assertError(ErrorCode.IDENTITY_VERIFICATION_INVALID);
        }

        // 이름 한도는 글자(코드 포인트) 수로 센다. 이모지 50개는 UTF-16으로 100자지만 50글자다
        respond(200, verified("di-value", "😀".repeat(50), "1993-05-17"));
        assertThat(provider().fetch(attempt()).name()).isEqualTo("😀".repeat(50));
    }

    @Test
    @DisplayName("유형을 알 수 없는 404·401·403·400·5xx·해석할 수 없는 응답·시간 초과는 503 IDENTITY_PROVIDER_UNAVAILABLE")
    void mapsProviderFailures() {
        respond(404, "not-json");
        assertError(ErrorCode.IDENTITY_PROVIDER_UNAVAILABLE);

        int[] statuses = {400, 401, 403, 500, 503};
        for (int status : statuses) {
            respond(status, "{\"type\":\"ERROR\",\"message\":\"error\"}");
            assertError(ErrorCode.IDENTITY_PROVIDER_UNAVAILABLE);
        }

        respond(200, "not-json");
        assertError(ErrorCode.IDENTITY_PROVIDER_UNAVAILABLE);

        respond(200, verified("di-value", "최모이", "1993-05-17"));
        delayMillis = 1_000;
        assertError(ErrorCode.IDENTITY_PROVIDER_UNAVAILABLE);
    }

    private PortOneIdentityVerificationProvider provider() {
        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        return new PortOneIdentityVerificationProvider(new IdentityProperties.PortOne(baseUrl,
                "store-test", "channel-test", "secret-test", Duration.ofMillis(300), Duration.ofMillis(300)));
    }

    private IdentityAttempt attempt() {
        return new IdentityAttempt(ID, AuthRoute.TEST_CHANNEL,
                Instant.parse("2026-11-28T00:10:00Z"), null);
    }

    private void respond(int status, String body) {
        this.responseStatus = status;
        this.responseBody = body;
    }

    private void assertError(ErrorCode expected) {
        PortOneIdentityVerificationProvider provider = provider();
        assertThatThrownBy(() -> provider.fetch(attempt()))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(expected);
    }

    // 설정한 KCP 테스트 채널로 인증을 마친 응답
    private static String verified(String di, String name, String birthDate) {
        return "{\"status\":\"VERIFIED\",\"id\":\"" + ID + "\","
                + "\"channel\":{\"id\":\"ch1\",\"key\":\"channel-test\",\"name\":\"kcp\",\"pgProvider\":\"KCP_V2\",\"pgMerchantId\":\"m1\",\"type\":\"TEST\"},"
                + "\"verifiedCustomer\":{\"id\":\"c1\",\"di\":" + json(di) + ",\"name\":" + json(name)
                + ",\"birthDate\":" + json(birthDate) + ",\"gender\":\"FEMALE\"}}";
    }

    private static String verifiedWithoutCustomer() {
        return "{\"status\":\"VERIFIED\",\"id\":\"" + ID + "\","
                + "\"channel\":{\"key\":\"channel-test\",\"pgProvider\":\"KCP_V2\",\"type\":\"TEST\"}}";
    }

    private static String verifiedWithChannel(String channelJson) {
        return "{\"status\":\"VERIFIED\",\"id\":\"" + ID + "\",\"channel\":" + channelJson + ","
                + "\"verifiedCustomer\":{\"id\":\"c1\",\"di\":\"di-value\",\"name\":\"최모이\",\"birthDate\":\"1993-05-17\"}}";
    }

    private static String json(String value) {
        return value == null ? "null" : "\"" + value + "\"";
    }

    private static void sleep(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}