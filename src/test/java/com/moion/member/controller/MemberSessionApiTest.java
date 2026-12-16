package com.moion.member.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.moion.member.support.BrowserSession;
import com.moion.member.support.BrowserSession.Result;
import com.moion.member.support.SignupApiTestSupport;
import com.moion.member.support.StubIdentityProvider;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// 로그인·로그아웃을 실제 HTTP 요청으로 확인한다(내장 서버 + MySQL)
// BrowserSession 하나가 브라우저 한 개다. 쿠키를 보관하고 CSRF 토큰을 헤더에 넣어 준다
// 가입 때의 본인인증 조회만 테스트 대역이고, 로그인·필터·세션·쿠키는 실제 코드가 동작한다
class MemberSessionApiTest extends SignupApiTestSupport {

    private static final String LOGIN = "/api/auth/login";
    private static final String LOGOUT = "/api/auth/logout";
    // 로그인해야 열리는 테스트 전용 조회 경로. 200이면 로그인 상태, 401이면 비로그인 상태
    private static final String PROBE = "/api/_test/session";
    private static final String EMAIL = email("session");

    @Test
    @DisplayName("가입 직후에는 익명이고 로그인하면 세션 ID가 바뀐다. 다음 요청에서 회원 번호만 확인된다")
    void rotatesAndPersists() {
        BrowserSession browser = newSession();
        // 1) 가입만으로는 로그인되지 않는다
        long id = signup(browser, PASSWORD);
        assertError(browser.get(PROBE), 401, "AUTH_REQUIRED");
        // 2) 로그인 전 세션 ID를 적어 두고 로그인한다
        String before = browser.sessionId();
        Result result = browser.login(EMAIL, PASSWORD);

        // 3) 응답 형식: 200, no-store, data에는 memberId 하나뿐이고 이메일은 없다
        assertThat(result.status()).isEqualTo(200);
        assertThat(result.code()).isEqualTo("OK");
        assertThat(result.body().path("success").asBoolean()).isTrue();
        assertThat(result.cacheControl()).contains("no-store");
        assertThat(result.body().path("data").size()).isEqualTo(1);
        assertThat(result.body().path("data").path("memberId").asLong()).isEqualTo(id);
        assertThat(result.body().toString().contains(EMAIL)).isFalse();
        // 4) 새 세션 쿠키가 내려왔고 로그인 전 ID와 다르다(세션 고정 방어)
        assertThat(browser.httpOnlySessionCookie()).isTrue();
        assertThat(before != null && browser.sessionId() != null && !before.equals(browser.sessionId())).isTrue();
        // 5) 로그인 전 ID로는 로그인 상태가 아니다. 새 쿠키로는 본인 번호가 확인된다
        assertError(browser.replay(PROBE, before), 401, "AUTH_REQUIRED");
        Result probe = browser.get(PROBE);
        assertThat(probe.status()).isEqualTo(200);
        assertThat(probe.body().path("memberId").asLong()).isEqualTo(id);
        assertThat(probe.body().path("minimal").asBoolean()).isTrue();
        // 6) 전혀 다른 브라우저는 여전히 비로그인이다
        assertError(newSession().get(PROBE), 401, "AUTH_REQUIRED");
    }

    @Test
    @DisplayName("오답·미가입·탈퇴는 같은 401이며 세션을 인증하지 않는다")
    void hidesAccountState() {
        BrowserSession browser = newSession();
        long id = signup(browser, PASSWORD);
        String before = browser.sessionId();
        // 비밀번호 오답 → 없는 이메일 → 탈퇴 상태 회원 순서로 시도한다. 세 응답이 완전히 같아야 한다
        assertFailed(browser.login(EMAIL, "오답"));
        assertFailed(browser.login(email("absent"), PASSWORD));
        // 탈퇴 기능이 아직 없어 DB 값을 직접 바꿔 탈퇴 상태를 만든다
        jdbcTemplate.update("UPDATE member SET status = 'WITHDRAWN' WHERE id = ?", id);
        assertFailed(browser.login(EMAIL, PASSWORD));
        // 실패한 로그인은 세션 ID를 바꾸지 않고 로그인 상태도 만들지 않는다
        assertThat(before.equals(browser.sessionId())).isTrue();
        assertError(browser.get(PROBE), 401, "AUTH_REQUIRED");
        assertThat(testMemberCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("필수 필드 누락·공백·잘못된 이메일·타입·JSON은 400, 지원하지 않는 미디어 타입은 415")
    void validatesJson() {
        BrowserSession browser = newSession();
        String good = "\"email\":\"" + EMAIL + "\"";
        // 빈 객체, 깨진 JSON, 타입 오류, 이메일 형식 오류, 공백뿐인 비밀번호, null, 254자를 넘는 이메일
        for (String json : List.of("{}", "{", "{\"email\":true,\"password\":\"test\"}",
                "{\"email\":\"invalid\",\"password\":\"test\"}", "{" + good + ",\"password\":7}",
                "{" + good + ",\"password\":\"  \"}", "{" + good + ",\"password\":null}",
                "{\"email\":\"" + "a".repeat(246) + "@signup.test\",\"password\":\"test\"}")) {
            assertError(browser.postWithToken(LOGIN, json, browser.csrfToken()), 400, "INVALID_INPUT");
        }
        // JSON이 아닌 Content-Type은 415. 어느 경우에도 로그인되지 않는다
        assertError(browser.postWithContentType(LOGIN, "{}", "text/plain"), 415, "INVALID_INPUT");
        assertError(browser.get(PROBE), 401, "AUTH_REQUIRED");
    }

    @Test
    @DisplayName("로그인 시 NFC 정규화는 가입과 같고 앞뒤 공백은 보존한다")
    void normalizesButNeverTrimsPasswords() {
        BrowserSession browser = newSession();
        // 앞뒤 공백과 한글이 들어간 비밀번호로 가입한다
        String password = " 가" + PASSWORD + " ";
        signup(browser, password);
        // 공백을 뗀 값은 다른 비밀번호다. 서버가 임의로 공백을 지우지 않는다
        assertFailed(browser.login(EMAIL, password.trim()));
        // NFD(한글 자모를 풀어 쓴 형태)로 보내도 서버가 NFC로 맞춰 같은 비밀번호로 본다
        assertThat(browser.login(EMAIL, Normalizer.normalize(password, Normalizer.Form.NFD)).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("UTF-8 72바이트는 로그인할 수 있고 같은 앞부분을 가진 초과 입력은 거부한다")
    void neverTruncates() {
        BrowserSession browser = newSession();
        // "가"는 UTF-8로 3바이트다. 24글자면 정확히 72바이트(BCrypt 한계)다
        String password = "가".repeat(24);
        signup(browser, password);
        // 73바이트는 앞 72바이트가 같아도 거부한다. 잘라서 비교하면 통과해 버리는 입력이다
        assertFailed(browser.login(EMAIL, password + "a"));
        assertThat(browser.login(EMAIL, password).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("로그인도 헤더만 허용하며 CSRF 실패가 잘못된 본문보다 먼저다")
    void checksCsrfBeforeLogin() {
        BrowserSession browser = newSession();
        // 토큰 없음, 틀린 값, 다른 브라우저의 토큰. 본문이 깨진 JSON이어도 400이 아니라 403이 먼저 나온다
        for (String token : Arrays.asList(null, "invalid", newSession().csrfToken())) {
            assertError(browser.postWithToken(LOGIN, "{", token), 403, "CSRF_INVALID");
        }
        // 올바른 토큰이라도 헤더가 아닌 요청 파라미터로만 보내면 거부한다
        assertError(browser.postWithParameterToken(LOGIN, "{}", browser.csrfToken()), 403, "CSRF_INVALID");
        assertError(browser.get(PROBE), 401, "AUTH_REQUIRED");
    }

    @Test
    @DisplayName("로그인 전 토큰은 거부되고 재조회한 토큰으로 로그아웃한다. 쿠키 삭제와 서버 무효화를 모두 검사한다")
    void logoutInvalidatesBoth() {
        BrowserSession browser = signedIn();
        // 로그인한 세션 ID를 적어 둔다(로그아웃 뒤 다시 보내 볼 값)
        String authenticated = browser.sessionId();
        // 로그인 전에 받은 토큰은 로그인 때 폐기됐다. 그 토큰으로는 로그아웃할 수 없고 로그인도 유지된다
        assertError(logout(browser), 403, "CSRF_INVALID");
        assertThat(browser.get(PROBE).status()).isEqualTo(200);
        // 로그인 상태에서 토큰을 새로 받아 로그아웃한다
        assertThat(browser.fetchCsrf().status()).isEqualTo(200);

        Result result = logout(browser);
        assertThat(result.status()).isEqualTo(200);
        assertThat(result.code()).isEqualTo("OK");
        assertThat(result.body().path("data").size()).isEqualTo(1);
        assertThat(result.body().path("data").path("loggedOut").asBoolean()).isTrue();
        assertThat(result.cacheControl()).contains("no-store");
        // 브라우저 쪽: 쿠키 만료 헤더가 왔고 보관함에서도 사라졌다
        assertThat(browser.clearedSessionCookie()).isTrue();
        assertThat(browser.sessionId() == null).isTrue();
        // 서버 쪽: 미리 복사해 둔 세션 ID를 다시 보내도 401이다. 회원 데이터는 그대로다
        assertError(browser.replay(PROBE, authenticated), 401, "AUTH_REQUIRED");
        assertError(browser.get(PROBE), 401, "AUTH_REQUIRED");
        assertThat(testMemberCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("로그아웃 직전 토큰은 새 세션에서 쓸 수 없다. 새 CSRF를 받으면 다시 로그인한다")
    void refreshAfterLogout() {
        BrowserSession browser = signedIn();
        browser.fetchCsrf();
        assertThat(logout(browser).status()).isEqualTo(200);
        // 로그아웃 전에 쓰던 토큰은 세션과 함께 사라졌다. 그대로 다시 로그인하면 403
        assertError(browser.login(EMAIL, PASSWORD), 403, "CSRF_INVALID");
        browser.fetchCsrf();
        // 새 토큰을 받은 뒤: 비로그인이므로 로그아웃은 401, 로그인은 다시 된다
        assertError(logout(browser), 401, "AUTH_REQUIRED");
        assertThat(browser.login(EMAIL, PASSWORD).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("로그아웃은 CSRF가 먼저다. 토큰만 있고 로그인이 없으면 401이다")
    void checksCsrfBeforeAuth() {
        // CSRF 토큰조차 받지 않은 새 브라우저
        BrowserSession browser = new BrowserSession(port);
        // 토큰이 없으면 로그인 여부를 따지기 전에 403
        assertError(logout(browser), 403, "CSRF_INVALID");
        browser.fetchCsrf();
        // 토큰은 유효하지만 로그인하지 않았으면 401
        assertError(logout(browser), 401, "AUTH_REQUIRED");
        assertError(browser.get(PROBE), 401, "AUTH_REQUIRED");
    }

    @Test
    @DisplayName("GET·기본 경로·틀린 헤더·파라미터만으로는 로그아웃되지 않는다")
    void rejectsLogoutBypasses() {
        BrowserSession browser = signedIn();
        browser.fetchCsrf();
        // 잘못된 토큰 세 가지와 파라미터 토큰으로는 로그아웃되지 않는다
        for (String token : Arrays.asList(null, "invalid", newSession().csrfToken())) {
            assertError(browser.postWithToken(LOGOUT, null, token), 403, "CSRF_INVALID");
        }
        assertError(browser.postWithParameterToken(LOGOUT, null, browser.csrfToken()), 403, "CSRF_INVALID");
        // GET /api/auth/logout, Spring Security 기본 경로 /logout(GET·POST)도 로그아웃 동작을 하지 않는다
        assertError(browser.get(LOGOUT), 403, "ACCESS_DENIED");
        assertThat(browser.get("/logout").status()).isEqualTo(403);
        assertThat(browser.postWithToken("/logout", null, browser.csrfToken()).status()).isEqualTo(403);
        // 위 시도를 모두 한 뒤에도 로그인은 그대로다
        assertThat(browser.get(PROBE).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("이미 로그인한 브라우저는 재로그인·본인인증 시작·가입을 할 수 없다")
    void preventsAuthenticatedSignupAndLogin() {
        BrowserSession browser = signedIn();
        browser.fetchCsrf();
        // 로그인한 브라우저가 유효한 토큰으로 다시 로그인·본인인증 시작·가입을 시도한다. 셋 다 403 ACCESS_DENIED
        assertError(browser.login(email("other"), PASSWORD), 403, "ACCESS_DENIED");
        assertError(browser.postWithToken("/api/identity-verifications", null, browser.csrfToken()),
                403, "ACCESS_DENIED");
        assertError(browser.postWithToken("/api/members", "{}", browser.csrfToken()), 403, "ACCESS_DENIED");
        // 원래 로그인은 유지되고 회원 수도 그대로다
        assertThat(browser.get(PROBE).status()).isEqualTo(200);
        assertThat(testMemberCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("잘못된 비밀번호로 실패하면 가입 준비 상태를 잃지 않는다")
    void failedLoginKeepsAttempt() {
        BrowserSession browser = newSession();
        // 본인인증만 시작해 둔 상태에서(아직 회원이 없다) 로그인을 시도해 실패한다
        String id = browser.startVerification();
        assertFailed(browser.login(EMAIL, PASSWORD));
        // 실패한 로그인은 세션을 건드리지 않는다. 시작해 둔 본인인증으로 그대로 가입할 수 있다
        assertThat(browser.signup(EMAIL, PASSWORD, id).status()).isEqualTo(201);
    }

    @Test
    @DisplayName("같은 세션에서 가입 조회 도중 로그인이 먼저 끝나면 뒤늦은 가입은 저장되지 않는다")
    void loginCancelsPendingSignup() throws Exception {
        finishPendingSignup(false);
    }

    @Test
    @DisplayName("가입 조회 중 로그인·로그아웃까지 완료되면 무효화된 세션의 가입도 409다")
    void logoutAlsoCancelsPendingSignup() throws Exception {
        finishPendingSignup(true);
    }

    // 위 두 테스트가 함께 쓰는 흐름. 가입 요청이 본인인증 결과를 기다리는 동안 같은 브라우저에서 로그인(또는 로그인 후 로그아웃)이 먼저 끝난다
    // sleep으로 시간을 맞추지 않는다. 래치 두 개로 "조회에 들어갔다"와 "이제 진행해도 된다"를 정확히 맞춘다
    private void finishPendingSignup(boolean logoutBeforeReturn) throws Exception {
        BrowserSession browser = newSession();
        // 먼저 회원 한 명을 가입시킨다(나중에 로그인할 계정)
        signup(browser, PASSWORD);
        // 같은 브라우저에서 다른 사람 명의로 두 번째 본인인증을 시작한다
        stub.willReturn(StubIdentityProvider.identity("DI-OTHER-SESSION", "다른회원"));
        String id = browser.startVerification();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        // 다음 인증 결과 조회는 entered를 내린 뒤 release가 열릴 때까지 멈춘다
        stub.pauseFetch(entered, release);
        try (var pool = Executors.newSingleThreadExecutor()) {
            // 별도 스레드에서 두 번째 가입을 보낸다. 조회 단계에서 멈춰 있게 된다
            var pending = pool.submit(() -> browser.signup(email("later"), PASSWORD, id));
            try {
                // 가입 요청이 조회에 들어간 것을 확인한 뒤, 그 사이에 로그인을 끝낸다
                assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(browser.login(EMAIL, PASSWORD).status()).isEqualTo(200);
                if (logoutBeforeReturn) {
                    browser.fetchCsrf();
                    assertThat(logout(browser).status()).isEqualTo(200);
                }
            } finally {
                // 멈춰 있던 조회를 풀어 준다. finally에 두어 위에서 실패해도 스레드가 남지 않는다
                release.countDown();
            }
            // 늦게 돌아온 가입은 저장 직전 재확인에서 409로 끝난다. 회원은 처음 한 명뿐이다
            assertError(pending.get(10, TimeUnit.SECONDS), 409, "IDENTITY_VERIFICATION_INVALID");
        }
        assertThat(testMemberCount()).isEqualTo(1);
        assertThat(browser.get(PROBE).status()).isEqualTo(logoutBeforeReturn ? 401 : 200);
    }

    @Test
    @DisplayName("저장된 해시 방식의 설정 오류는 인증 실패와 구분하면서 민감한 내용은 감춘다")
    void unsupportedHashIsInternalError() {
        BrowserSession browser = newSession();
        long id = signup(browser, PASSWORD);
        // 저장된 해시의 방식 표시를 서버가 모르는 값으로 바꾼다(설정·데이터 오류 상황)
        jdbcTemplate.update("UPDATE member SET password_hash = ? WHERE id = ?", "{unknown}fixture", id);
        Result failed = browser.login(EMAIL, PASSWORD);
        // 비밀번호가 틀린 것이 아니므로 401이 아니라 500이다. 응답에 해시·이메일·비밀번호가 섞여 나오지 않는다
        assertError(failed, 500, "INTERNAL_ERROR");
        assertThat(failed.body().toString()).doesNotContain("fixture", EMAIL, PASSWORD);
        assertError(browser.get(PROBE), 401, "AUTH_REQUIRED");
    }

    @Test
    @DisplayName("한 브라우저가 로그아웃해도 같은 회원의 다른 로그인 세션은 유지된다")
    void logoutIsPerSession() {
        BrowserSession first = signedIn();
        // 같은 회원이 브라우저 두 개에서 로그인한다
        BrowserSession second = newSession();
        assertThat(second.login(EMAIL, PASSWORD).status()).isEqualTo(200);
        // 첫 번째 브라우저만 로그아웃한다. 두 번째 브라우저의 로그인은 그대로다
        first.fetchCsrf();
        assertThat(logout(first).status()).isEqualTo(200);
        assertError(first.get(PROBE), 401, "AUTH_REQUIRED");
        assertThat(second.get(PROBE).status()).isEqualTo(200);
    }

    // 가입하고 로그인까지 마친 브라우저
    private BrowserSession signedIn() {
        BrowserSession browser = newSession();
        signup(browser, PASSWORD);
        assertThat(browser.login(EMAIL, PASSWORD).status()).isEqualTo(200);
        return browser;
    }

    // 본인인증 시작 → 가입. 가입된 회원 번호를 돌려준다
    private long signup(BrowserSession browser, String password) {
        Result result = browser.signup(EMAIL, password, browser.startVerification());
        assertThat(result.status()).isEqualTo(201);
        return result.body().path("data").path("memberId").asLong();
    }

    // 마지막으로 받은 토큰으로 로그아웃 요청(본문 없음)
    private Result logout(BrowserSession browser) {
        return browser.postWithToken(LOGOUT, null, browser.csrfToken());
    }

    // 로그인 실패 응답은 어떤 이유든 상태·코드·문구·빈 errors가 같아야 한다
    private void assertFailed(Result result) {
        assertError(result, 401, "LOGIN_FAILED");
        assertThat(result.body().path("message").asString()).isEqualTo("이메일 또는 비밀번호를 확인해 주세요.");
        assertThat(result.body().path("errors").size()).isZero();
    }

    // 공통 오류 형식 확인: success=false, errors 배열, timestamp 있음, data 없음
    private void assertError(Result result, int status, String code) {
        assertThat(result.status()).isEqualTo(status);
        assertThat(result.code()).isEqualTo(code);
        assertThat(result.body().path("success").asBoolean()).isFalse();
        assertThat(result.body().path("errors").isArray()).isTrue();
        assertThat(result.body().path("timestamp").asString()).isNotBlank();
        assertThat(result.body().has("data")).isFalse();
    }
}
