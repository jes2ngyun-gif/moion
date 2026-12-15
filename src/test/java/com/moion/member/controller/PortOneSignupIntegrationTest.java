package com.moion.member.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.moion.TestcontainersConfiguration;
import com.moion.infra.identity.PortOneIdentityVerificationProvider;
import com.moion.member.service.DiHasher;
import com.moion.member.service.IdentityVerificationProvider;
import com.moion.member.support.BrowserSession;
import com.moion.member.support.BrowserSession.Result;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

// 회원가입 API → 실제 PortOne 어댑터 → 로컬 HTTP 응답 서버(PortOne 대신) → MySQL 저장까지 한 번에 확인한다
// 다른 가입 테스트는 가짜 제공자(@Primary StubIdentityProvider)를 끼우지만, 이 테스트는 실제 어댑터가 HTTP로 조회하고
// 그 결과로 회원이 커밋되는지를 봐야 해서 SignupTestConfiguration·SignupApiTestSupport를 쓰지 않는다
// 상점 ID·채널 키·API 시크릿은 모두 가짜 값이다. 실제 PortOne으로는 요청이 나가지 않는다
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "moion.identity.route=TEST_CHANNEL",
        "moion.identity.portone.store-id=store-test",
        "moion.identity.portone.channel-key=channel-test",
        "moion.identity.portone.api-secret=secret-test"
})
@Import(TestcontainersConfiguration.class)
@ActiveProfiles("demo")
class PortOneSignupIntegrationTest {

    private static final String PASSWORD = "moion-password-1";
    private static final String DI = "synthetic-di-portone-01";
    private static final String NAME = "시연회원";
    private static final String BIRTH_DATE = "1990-01-01";

    // PortOne 대신 응답하는 로컬 서버. 스프링이 뜨기 전에 포트가 있어야 하므로 정적 초기화에서 먼저 띄운다
    private static final HttpServer PORTONE = startPortOneStub();
    private static final AtomicInteger lookupCount = new AtomicInteger();
    private static final AtomicReference<String> lastPath = new AtomicReference<>();
    private static final AtomicReference<String> lastQuery = new AtomicReference<>();
    private static final AtomicReference<String> lastAuthorization = new AtomicReference<>();
    private static final AtomicReference<Throwable> handlerFailure = new AtomicReference<>();
    // 응답 본문 틀. 요청 경로의 ID를 그대로 넣어 "이번에 요청한 ID의 결과"가 되게 한다
    private static final AtomicReference<String> responseTemplate = new AtomicReference<>();

    @DynamicPropertySource
    static void portOneBaseUrl(DynamicPropertyRegistry registry) {
        registry.add("moion.identity.portone.base-url",
                () -> "http://127.0.0.1:" + PORTONE.getAddress().getPort());
    }

    @AfterAll
    static void stopPortOneStub() {
        PORTONE.stop(0);
    }

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private IdentityVerificationProvider identityVerificationProvider;

    @Autowired
    private DiHasher diHasher;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void resetState() {
        deleteTestMembers();
        lookupCount.set(0);
        lastPath.set(null);
        lastQuery.set(null);
        lastAuthorization.set(null);
        handlerFailure.set(null);
        responseTemplate.set(verifiedTemplate());
    }

    @AfterEach
    void cleanUp() {
        deleteTestMembers();
        // 응답 서버 스레드에서 난 예외를 삼키지 않고 테스트 스레드에서 실패로 드러낸다
        assertThat(handlerFailure.get()).isNull();
    }

    @Test
    @DisplayName("가짜 제공자가 끼어들지 않고 실제 PortOne 어댑터가 등록돼 있다")
    void usesRealPortOneAdapter() {
        assertThat(identityVerificationProvider).isInstanceOf(PortOneIdentityVerificationProvider.class);
    }

    @Test
    @DisplayName("demo + TEST_CHANNEL에서 시연 화면·스크립트·스타일 GET은 모두 200")
    void servesDemoPageForTestChannel() {
        BrowserSession browser = new BrowserSession(port);

        assertThat(browser.get("/demo/signup.html").status()).isEqualTo(200);
        assertThat(browser.get("/demo/signup.js").status()).isEqualTo(200);
        assertThat(browser.get("/demo/demo.css").status()).isEqualTo(200);
        assertThat(testMemberCount()).isZero();
        assertThat(lookupCount.get()).isZero();
    }

    @Test
    @DisplayName("CSRF → 인증 시작 → 가입: 시작 때는 조회 0회, 가입 때 GET 1회로 확인하고 TEST_CHANNEL 회원 1명을 커밋한다")
    void verifiesThroughPortOneAndCommitsMember() {
        BrowserSession browser = new BrowserSession(port);
        Result csrf = browser.fetchCsrf();
        assertThat(csrf.status()).isEqualTo(200);
        assertThat(csrf.code()).isEqualTo("OK");

        // 인증 시작: 서버는 세션에 요청 ID만 묶고 PortOne에는 아직 묻지 않는다
        Result start = browser.postWithToken("/api/identity-verifications", null, browser.csrfToken());
        assertThat(start.status()).isEqualTo(201);
        assertThat(start.code()).isEqualTo("OK");
        assertThat(start.body().path("data").path("authRoute").asString()).isEqualTo("TEST_CHANNEL");
        assertThat(start.body().path("data").path("storeId").asString()).isEqualTo("store-test");
        assertThat(start.body().path("data").path("channelKey").asString()).isEqualTo("channel-test");
        String id = start.body().path("data").path("identityVerificationId").asString();
        assertThat(lookupCount.get()).isZero();

        // 가입: 이때 실제 어댑터가 로컬 응답 서버로 단건 조회를 한 번 보낸다
        Result signup = browser.signup(email("ok"), PASSWORD, id);
        assertThat(signup.status()).isEqualTo(201);
        assertThat(signup.code()).isEqualTo("OK");
        assertThat(signup.body().path("data").path("identityVerified").asBoolean()).isTrue();
        long memberId = signup.body().path("data").path("memberId").asLong();
        assertThat(memberId).isPositive();

        // 조회 요청이 PortOne 계약대로 갔는가: 경로의 ID, storeId 쿼리, PortOne 인증 헤더
        assertThat(lookupCount.get()).isEqualTo(1);
        assertThat(lastPath.get()).isEqualTo("/identity-verifications/" + id);
        assertThat(lastQuery.get()).isEqualTo("storeId=store-test");
        assertThat(lastAuthorization.get()).isEqualTo("PortOne secret-test");

        // 서버가 커밋한 행을 응답의 회원 번호로 다시 읽는다
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT email, password_hash, name, di_hash, birth_date, auth_route, is_operator, status "
                        + "FROM member WHERE id = ?", memberId);
        assertThat(row.get("email")).isEqualTo(email("ok"));
        assertThat(row.get("auth_route")).isEqualTo("TEST_CHANNEL");
        assertThat(row.get("name")).isEqualTo(NAME);
        assertThat(row.get("birth_date")).isEqualTo(Date.valueOf(BIRTH_DATE));
        assertThat(row.get("di_hash")).isEqualTo(diHasher.hash(DI));
        assertThat(passwordEncoder.matches(PASSWORD, (String) row.get("password_hash"))).isTrue();
        assertThat(row.get("status")).isEqualTo("ACTIVE");
        assertThat(row.get("is_operator")).isEqualTo(false);
        assertThat(testMemberCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("가입에 쓴 요청 ID를 같은 세션에서 다시 보내면 PortOne에 다시 묻지 않고 409 IDENTITY_VERIFICATION_INVALID")
    void rejectsReusedVerificationWithoutLookup() {
        BrowserSession browser = new BrowserSession(port);
        browser.fetchCsrf();
        String id = browser.startVerification();
        assertThat(browser.signup(email("reuse"), PASSWORD, id).status()).isEqualTo(201);
        assertThat(lookupCount.get()).isEqualTo(1);

        Result again = browser.signup(email("reuse-2"), PASSWORD, id);

        assertThat(again.status()).isEqualTo(409);
        assertThat(again.code()).isEqualTo("IDENTITY_VERIFICATION_INVALID");
        assertThat(lookupCount.get()).isEqualTo(1);
        assertThat(testMemberCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("인증 결과에 DI가 없으면 409 IDENTITY_VERIFICATION_INVALID이고 회원은 저장되지 않는다")
    void rejectsMissingDi() {
        responseTemplate.set(verifiedTemplate().replace("\"di\":\"" + DI + "\",", ""));
        BrowserSession browser = new BrowserSession(port);
        browser.fetchCsrf();
        String id = browser.startVerification();

        Result result = browser.signup(email("no-di"), PASSWORD, id);

        assertThat(result.status()).isEqualTo(409);
        assertThat(result.code()).isEqualTo("IDENTITY_VERIFICATION_INVALID");
        assertThat(lookupCount.get()).isEqualTo(1);
        assertThat(testMemberCount()).isZero();
    }

    @Test
    @DisplayName("채널 키가 빠져 판단할 수 없으면 503, 정상 응답으로 돌아오면 같은 요청 ID로 다시 제출해 201")
    void recoversAfterChannelKeyIsMissing() {
        responseTemplate.set(verifiedTemplate().replace("\"key\":\"channel-test\",", ""));
        BrowserSession browser = new BrowserSession(port);
        browser.fetchCsrf();
        String id = browser.startVerification();

        Result first = browser.signup(email("recover"), PASSWORD, id);
        assertThat(first.status()).isEqualTo(503);
        assertThat(first.code()).isEqualTo("IDENTITY_PROVIDER_UNAVAILABLE");
        assertThat(testMemberCount()).isZero();

        // 외부 조회만 실패했으므로 요청 ID는 그대로 살아 있다. MOCK으로 넘어가지 않고 다시 조회한다
        responseTemplate.set(verifiedTemplate());
        Result second = browser.signup(email("recover"), PASSWORD, id);

        assertThat(second.status()).isEqualTo(201);
        assertThat(second.code()).isEqualTo("OK");
        assertThat(lookupCount.get()).isEqualTo(2);
        assertThat(testMemberCount()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT auth_route FROM member WHERE email = ?", String.class, email("recover")))
                .isEqualTo("TEST_CHANNEL");
    }

    // 설정한 KCP 테스트 채널로 인증을 마친 응답. {id}는 요청 경로의 ID로 바뀐다
    private static String verifiedTemplate() {
        return "{\"id\":\"{id}\",\"status\":\"VERIFIED\","
                + "\"channel\":{\"type\":\"TEST\",\"pgProvider\":\"KCP_V2\",\"key\":\"channel-test\",\"id\":\"ch1\"},"
                + "\"verifiedCustomer\":{\"di\":\"" + DI + "\",\"name\":\"" + NAME + "\",\"birthDate\":\"" + BIRTH_DATE + "\"}}";
    }

    private static HttpServer startPortOneStub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", PortOneSignupIntegrationTest::handleLookup);
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void handleLookup(HttpExchange exchange) throws IOException {
        try {
            lookupCount.incrementAndGet();
            String path = exchange.getRequestURI().getPath();
            lastPath.set(path);
            lastQuery.set(exchange.getRequestURI().getRawQuery());
            lastAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            String id = path.substring(path.lastIndexOf('/') + 1);
            byte[] body = responseTemplate.get().replace("{id}", id).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=UTF-8");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        } catch (RuntimeException | IOException e) {
            handlerFailure.compareAndSet(null, e);
            throw e;
        } finally {
            exchange.close();
        }
    }

    private static String email(String localPart) {
        return localPart + "@portone-signup.test";
    }

    private int testMemberCount() {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM member WHERE email LIKE '%@portone-signup.test'", Integer.class);
        return count == null ? 0 : count;
    }

    private void deleteTestMembers() {
        jdbcTemplate.update("DELETE FROM member WHERE email LIKE '%@portone-signup.test'");
    }
}