package com.moion.member.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.moion.global.api.BusinessException;
import com.moion.global.api.ErrorCode;
import com.moion.member.service.DiHasher;
import com.moion.member.support.BrowserSession;
import com.moion.member.support.BrowserSession.Result;
import com.moion.member.support.SignupApiTestSupport;
import com.moion.member.support.StubIdentityProvider;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;

class MemberSignupApiTest extends SignupApiTestSupport {

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private DiHasher diHasher;

    // 첫 요청이 400으로 거절될 때, 서버는 세션에 있는 인증 요청 ID를 소비할까??
    @Test
    @DisplayName("14자 비밀번호로 가입에 실패해도 인증 요청은 남아 있기 때문에 같은 요청 ID로 비밀번호만 고쳐서 가입할 수 있다")
    void retriesWithSameVerificationAfterShortPassword() {
        BrowserSession browser = newSession();
        String identityVerificationId = browser.startVerification();

        Result shortPassword = browser.signup(email("retry"), "a".repeat(14), identityVerificationId);

        assertInvalidInput(shortPassword, "password");             // 첫 요청이 400, INVALID_INPUT, password 오류인가?
        assertThat(testMemberCount()).isZero();                         // 이때 회원이 0명인가?

        Result fixed = browser.signup(email("retry"), "a".repeat(15), identityVerificationId);

        assertThat(fixed.status()).isEqualTo(201);              // 두번째 요청이 201인가?
        assertThat(fixed.code()).isEqualTo("OK");               // 업무 코드가 ok인가?
        assertThat(testMemberCount()).isEqualTo(1);             // 회원이 1명인가??
        // 소비하지 않는다. 비밀번호 검사(PasswordPolicy)가 세션 확인보다 먼저라서 인증 요청을 건드리지 않고 400으로 끝난다. 그래서 같은 ID로 다시 가입할 수 있다
    }

    // 비밀번호와 DI는 DB에 어떤 모양으로 저장될까??
    @Test
    @DisplayName("정상 가입: 201, 일반 회원 1명, 비밀번호·DI는 해시로 저장, 가입 뒤에도 비로그인")
    void signsUpMember() {
        BrowserSession browser = newSession();                                  // 새 브라우저(새 세션) 하나를 연다
        String identityVerificationId = browser.startVerification();           // 본인인증 시작: 서버가 인증 요청 ID를 발급하고 세션에 기억한다
        stub.willReturn(StubIdentityProvider.identity("DI-PERSON-1", "최모이"));   // 가짜 본인인증 업체가 "이 사람은 DI-PERSON-1, 최모이"라고 답하게 정한다

        Result signup = browser.signup(email("person1"), PASSWORD, identityVerificationId);   // 올바른 이메일·비밀번호로 가입 요청

        // ── 응답 확인 ──
        assertThat(signup.status()).isEqualTo(201);                             // 201 Created인가?
        assertThat(signup.code()).isEqualTo("OK");                              // 업무 코드가 OK인가?
        long memberId = signup.body().path("data").path("memberId").asLong();   // 응답 data에서 새 회원 번호를 꺼낸다
        assertThat(memberId).isPositive();                                      // 회원 번호가 1 이상인가? (DB가 실제로 발급했는가)
        assertThat(signup.body().path("data").path("identityVerified").asBoolean()).isTrue();   // 본인인증된 회원으로 표시되는가?

        // ── DB에 실제로 저장된 값 확인 ──
        Map<String, Object> row = jdbcTemplate.queryForMap("SELECT * FROM member WHERE id = ?", memberId);   // API를 거치지 않고 DB에서 그 회원 한 줄을 직접 읽는다
        assertThat(row.get("email")).isEqualTo(email("person1"));               // 이메일이 그대로 저장됐는가?

        String passwordHash = (String) row.get("password_hash");
        assertThat(passwordHash).startsWith("{bcrypt}").doesNotContain(PASSWORD);   // 비밀번호는 {bcrypt}로 시작하는 해시이고, 원문은 어디에도 없는가?
        assertThat(passwordEncoder.matches(PASSWORD, passwordHash)).isTrue();       // 원래 비밀번호를 넣으면 이 해시와 일치한다고 판정되는가? (로그인 때 쓸 검사)

        assertThat(row.get("di_hash")).isEqualTo(diHasher.hash("DI-PERSON-1"));     // DI는 원문이 아니라 해시로 저장됐고, 같은 DI는 같은 해시가 나오는가?
        assertThat((String) row.get("di_hash")).matches("[0-9a-f]{64}");            // DI 해시가 소문자 16진수 64글자인가? (HMAC-SHA-256 모양)

        assertThat(row.get("name")).isEqualTo("최모이");                          // 이름은 사용자 입력이 아니라 본인인증 결과에서 왔는가?
        assertThat(row.get("birth_date").toString()).isEqualTo("1993-05-17");   // 생년월일도 본인인증 결과(가짜 업체 기본값)에서 왔는가?
        assertThat(row.get("auth_route")).isEqualTo("MOCK");                    // 테스트 환경이라 인증 경로가 MOCK으로 기록됐는가?
        assertThat(row.get("is_operator")).isEqualTo(false);                    // 운영자가 아닌 일반 회원인가?
        assertThat(row.get("status")).isEqualTo("ACTIVE");                      // 바로 활성 상태인가?
        assertThat(testMemberCount()).isEqualTo(1);                             // 회원이 정확히 1명인가?

        // ── 가입했다고 로그인된 건 아니다 ──
        Result authStatus = browser.get("/test/auth-status");                   // 테스트 전용 주소: "지금 요청한 사람이 누구로 인식되나"를 알려 준다
        assertThat(authStatus.body().path("anonymous").asBoolean()).isTrue();   // 가입한 같은 세션인데도 여전히 익명(비로그인)인가?

        // 201 OK 응답, 활성 일반 회원 1명 저장, 비밀번호·DI 해시 저장, 가입 직후 비로그인 상태까지 확인
    }

    // 이메일이 잘못되면 어느 단계에서 거절될까?? 인증 요청은 남아 있을까??
    @Test
    @DisplayName("이메일이 없거나 254자를 넘으면 400 INVALID_INPUT(email), 회원 0명")
    void rejectsInvalidEmail() {
        BrowserSession browser = newSession();                                  // 새 브라우저(새 세션) 하나를 연다
        String identityVerificationId = browser.startVerification();            // 본인인증 시작: 인증 요청 ID를 받는다
        String tooLongEmail = "a".repeat(243) + "@signup.test";           // 243자 + "@signup.test" 12자 = 255자 -> 한도 254자보다 1자 길다

        assertInvalidInput(browser.signup(null, PASSWORD, identityVerificationId), "email");            // 이메일이 아예 없다면 400, INVALID_INPUT, 이메일 오류인가?
        assertInvalidInput(browser.signup(tooLongEmail, PASSWORD, identityVerificationId), "email");          // 255자 이메일이면 400, INVALID_INPUT,  email 오류인가?
        assertThat(testMemberCount()).isZero();                                                                     // 두 번 다 거절돼서 회원이 0명인가?

        // 이메일 형식 검사(@Valid)는 요청이 컨트롤러에 들어오는 입구에서 먼저 막는다
        // 그래서 세션의 인증 요청까지 가지 않고, 같은 ID로 두 번째 요청을 보내도 409가 아니라 400이 나온다
    }

    // Jackson은 숫자를 문자열 필드에 넣어 줄까, 거절할까??
    @Test
    @DisplayName("비밀번호를 JSON 숫자로 보내면 문자열로 바꾸지 않고 400 INVALID_INPUT(password), 회원 0명")
    void rejectsNonStringPassword() {
        BrowserSession browser = newSession();                                  // 새 브라우저(새 세션) 하나를 연다
        String identityVerificationId = browser.startVerification();           // 본인인증 시작: 인증 요청 ID를 받는다
        String numericPassword = "{\"email\":\"" + email("numeric") + "\",\"password\":12345678,"   // password 값에 따옴표가 없다 → 문자열이 아니라 JSON 숫자
                + "\"identityVerificationId\":\"" + identityVerificationId + "\"}";

        Result result = browser.postWithToken("/api/members", numericPassword, browser.csrfToken());   // signup()은 문자열만 만들 수 있어서, JSON을 직접 써서 보낸다

        assertInvalidInput(result, "password");                                 // 400, INVALID_INPUT, password 오류인가?
        assertThat(testMemberCount()).isZero();                                 // 가입되지 않아 회원이 0명인가?

        // 거절한다. JsonConfig가 문자열 필드에 숫자·불리언이 오면 바꾸지 말고 실패하라고 설정해 두었다
        // 설정이 없으면 Jackson이 12345678을 "12345678"로 몰래 바꿔 받아 준다
    }

    // 이모지 14개는 UTF-8로 56바이트라 72바이트 안인데 왜 거절될까??
    @Test
    @DisplayName("이모지 14개·짝 없는 서로게이트·73바이트·가 25개 비밀번호는 400 INVALID_INPUT, 같은 요청 ID로 올바른 비밀번호는 가입된다")
    void rejectsPasswordOutsideRules() {
        BrowserSession browser = newSession();                                  // 새 브라우저(새 세션) 하나를 연다
        String identityVerificationId = browser.startVerification();            // 본인인증 시작: 인증 요청 ID를 받는다
        // 이모지 😀(U+1F600) 14개: UTF-8 56바이트지만 코드 포인트는 14개
        String emoji14 = "\uD83D\uDE00".repeat(14);                             // 😀 하나 = Java 안에서는 2칸(\uD83D + \uDE00), 사람 눈에는 1글자
        // ASCII 15자 뒤에 짝이 없는 서로게이트(U+D800). JSON 문자열 이스케이프로 본문에 그대로 보낸다
        String loneSurrogatePassword = "{\"email\":\"" + email("surrogate") + "\",\"password\":\""
                + "a".repeat(15) + "\\uD800\",\"identityVerificationId\":\"" + identityVerificationId + "\"}";   // 반쪽짜리 글자를 JSON에 직접 써서 보낸다

        assertInvalidInput(browser.signup(email("emoji14"), emoji14, identityVerificationId), "password");                   // 이모지 14개: 14글자 → 15자 미만이라 거절되는가?
        assertInvalidInput(browser.postWithToken("/api/members", loneSurrogatePassword, browser.csrfToken()), "password");      // 깨진 글자 섞임: UTF-8로 바꿀 수 없어 거절되는가?
        assertInvalidInput(browser.signup(email("ascii73"), "a".repeat(73), identityVerificationId), "password");            // 영문 73자: 73바이트 → 72바이트 초과라 거절되는가?
        assertInvalidInput(browser.signup(email("hangul25"), "가".repeat(25), identityVerificationId), "password");          // 가 25개: 25글자지만 75바이트 → 72바이트 초과라 거절되는가?
        assertThat(testMemberCount()).isZero();                                 // 네 번 다 거절돼서 회원이 0명인가?

        // 거부된 요청이 인증 요청을 소비하지 않았다
        Result ok = browser.signup(email("valid"), PASSWORD, identityVerificationId);   // 네 번 거절된 그 ID로 올바른 비밀번호를 보낸다
        assertThat(ok.status()).isEqualTo(201);                                         // 가입되는가? (인증 요청이 아직 살아 있는가)

        // 이모지 하나는 코드 포인트 1개(UTF-16으로는 2칸)라서 14개는 15자 미만이다
        // codePointCount() 대신 length()로 세면 28자로 세어 통과해 버리는데, 이 사례가 그 실수를 잡는다
    }

    // 딱 72바이트면 받아 줄까, 거절할까??
    @Test
    @DisplayName("비밀번호 상한 경계: ASCII 72바이트와 가 24개(72바이트)는 가입된다")
    void acceptsPasswordUpperBoundaries() {
        stub.willReturn(StubIdentityProvider.identity("DI-ASCII-72", "영문회원"));           // 첫 번째 사람: 가짜 업체가 "DI-ASCII-72, 영문회원"이라고 답하게 한다
        BrowserSession ascii = newSession();                                                          // 첫 번째 사람의 브라우저
        Result ascii72 = ascii.signup(email("ascii72"), "a".repeat(72), ascii.startVerification());   // 영문 72자 = 72바이트로 가입 (인증 시작과 가입을 한 줄에)

        stub.willReturn(StubIdentityProvider.identity("DI-HANGUL-24", "한글회원"));          // 두 번째 사람: 다른 DI로 답하게 바꾼다
        BrowserSession hangul = newSession();                                                         // 두 번째 사람의 브라우저 (세션도 따로)
        Result hangul24 = hangul.signup(email("hangul24"), "가".repeat(24), hangul.startVerification());   // 가 24개 = 24 × 3바이트 = 72바이트로 가입

        assertThat(ascii72.status()).isEqualTo(201);                            // 72바이트 딱 맞는 영문 비밀번호가 가입되는가?
        assertThat(hangul24.status()).isEqualTo(201);                           // 72바이트 딱 맞는 한글 비밀번호도 가입되는가?
        assertThat(testMemberCount()).isEqualTo(2);                             // 두 사람 모두 저장돼 회원이 2명인가?

        // 받아 준다. 한도는 "72바이트 이하"라서 72는 통과, 73부터 거절이다 (사례 5와 짝)
    }

    // 화면에 똑같이 보이는 "가"가 서로 다른 값이면, 같은 비밀번호로 인정될까??
    @Test
    @DisplayName("분해형 가 24개(정규화 전 144바이트)는 NFC 정규화 뒤 72바이트라 가입되고, 저장된 해시는 완성형 입력과 일치한다")
    void normalizesPasswordToNfc() {
        // 두 입력이 화면에서 같게 보이므로 코드 포인트를 이스케이프로 명시한다
        // 분해형 가 = 초성 ㄱ(U+1100) + 중성 ㅏ(U+1161), 완성형 가 = U+AC00
        String decomposed = "\u1100\u1161".repeat(24);                          // 조각 두 개로 만든 가 24개: 48 코드 포인트, 144바이트 (조각 하나가 3바이트)
        String composed = "\uAC00".repeat(24);                                  // 한 덩어리 가 24개: 24 코드 포인트, 72바이트
        BrowserSession browser = newSession();                                         // 새 브라우저(새 세션) 하나를 연다

        Result signup = browser.signup(email("nfc"), decomposed, browser.startVerification());   // 분해형(144바이트)으로 가입을 시도한다

        assertThat(signup.status()).isEqualTo(201);                                              // 144바이트인데도 가입되는가? (정규화 후 72바이트로 검사했는가)
        long memberId = signup.body().path("data").path("memberId").asLong();   // 새 회원 번호를 꺼낸다
        String passwordHash = jdbcTemplate.queryForObject(
                "SELECT password_hash FROM member WHERE id = ?", String.class, memberId);   // DB에서 비밀번호 해시만 직접 읽는다
        assertThat(passwordHash).startsWith("{bcrypt}");                        // BCrypt 해시로 저장됐는가?
        assertThat(passwordEncoder.matches(composed, passwordHash)).isTrue();   // 분해형으로 가입했는데, 완성형으로 확인해도 일치하는가?

        // 인정된다. 서버가 검사·해시 전에 먼저 NFC(완성형)로 바꾸기 때문에, 어떤 방식으로 입력해도 같은 비밀번호가 된다
    }

    // 로그인도 안 한 손님이 CSRF 토큰을 받을 수 있을까? 받은 토큰으로 POST가 통과될까??
    @Test
    @DisplayName("로그인 전에도 CSRF 토큰을 받고, 그 토큰으로 본인인증을 시작할 수 있다")
    void issuesCsrfTokenAndAcceptsItOnPost() {
        BrowserSession browser = new BrowserSession(port);                      // newSession()을 쓰지 않는다: 그건 토큰까지 자동으로 받아 오니, 이번엔 토큰 받기를 직접 확인하려고 빈 브라우저만 연다

        Result csrf = browser.fetchCsrf();                                      // GET /api/auth/csrf: 토큰 발급 요청 (받은 토큰은 browser 안에 보관된다)

        assertThat(csrf.status()).isEqualTo(200);                               // 비로그인인데도 200으로 발급되는가?
        assertThat(csrf.code()).isEqualTo("OK");                                // 업무 코드가 OK인가?
        assertThat(csrf.body().path("data").path("headerName").asString()).isEqualTo("X-XSRF-TOKEN");   // "토큰은 이 헤더 이름으로 보내라"고 알려 주는가?
        assertThat(browser.csrfToken()).isNotBlank();                                      // 실제 토큰 값이 들어 있는가?
        assertThat(csrf.cacheControl()).contains("no-store");                              // 응답에 "저장하지 마라"(no-store)가 붙어 있는가?

        Result start = browser.postWithToken("/api/identity-verifications", null, browser.csrfToken());   // 받은 토큰을 X-XSRF-TOKEN 헤더에 넣어 본인인증 시작(POST)
        assertThat(start.status()).isEqualTo(201);                              // CSRF 검사를 통과해 201이 나오는가?
        assertThat(start.code()).isEqualTo("OK");                               // 업무 코드가 OK인가?
        assertThat(testMemberCount()).isZero();                                 // 본인인증 시작만 했으니 회원은 아직 0명인가?

        // 받을 수 있고, 통과된다. 가입 전 손님도 POST를 보내야 하니 토큰 발급은 로그인 없이 열어 둔다
    }

    // 토큰이 없거나, 엉터리거나, 남의 토큰이면 막힐까? 막힌 요청이 내 인증 요청을 망가뜨리진 않을까??
    @Test
    @DisplayName("두 POST는 토큰 없음·잘못된 토큰·다른 세션 토큰을 403 CSRF_INVALID로 거부하고, 기존 인증 요청은 그대로 남는다")
    void rejectsMissingOrWrongCsrfToken() {
        BrowserSession browser = newSession();                                  // 내 브라우저 (토큰 받아 둠)
        BrowserSession other = newSession();                                    // 다른 사람 브라우저 (그 사람 세션의 진짜 토큰을 갖고 있음)
        String identityVerificationId = browser.startVerification();            // 내 브라우저에서 정상적으로 본인인증 시작 -> 인증 요청이 세션에 남아 있다
        String signupJson = "{\"email\":\"" + email("csrf") + "\",\"password\":\"" + PASSWORD
                + "\",\"identityVerificationId\":\"" + identityVerificationId + "\"}";   // signup()은 내 토큰을 자동으로 넣으니, 나쁜 토큰을 넣으려고 JSON을 직접 만든다
        String[] badTokens = {null, "wrong-token", other.csrfToken()};          // 나쁜 토큰 3종: ① 헤더 없음 ② 아무렇게나 쓴 값 ③ 다른 세션의 진짜 토큰

        for (String badToken : badTokens) {                                     // 나쁜 토큰 3종을 하나씩
            Result start = browser.postWithToken("/api/identity-verifications", null, badToken);   // 본인인증 시작 POST
            Result signup = browser.postWithToken("/api/members", signupJson, badToken);           // 회원가입 POST

            assertCsrfInvalid(start);                                           // 403, CSRF_INVALID, 공통 오류 모양인가?
            assertCsrfInvalid(signup);                                          // 가입도 똑같이 403으로 막히는가?
        }
        assertThat(testMemberCount()).isZero();                                 // 다 막혀서 회원이 0명인가?

        // 거부된 요청이 기존 인증 요청을 바꾸거나 소비하지 않았다
        Result signup = browser.signup(email("csrf"), PASSWORD, identityVerificationId);   // 이번엔 내 올바른 토큰으로, 처음 받은 인증 요청 ID로 가입
        assertThat(signup.status()).isEqualTo(201);                             // 가입되는가? (막힌 요청들이 내 인증 요청을 건드리지 않았는가)

        // 막힌다. CSRF 검사는 컨트롤러보다 앞의 필터에서 하므로, 거부된 요청은 세션의 인증 요청까지 닿지 못한다
    }

    // 토큰 값은 맞는데 헤더가 아니라 주소 파라미터로 보내면 받아 줄까??
    @Test
    @DisplayName("유효한 토큰이라도 헤더 대신 요청 파라미터로만 보내면 두 POST 모두 403 CSRF_INVALID")
    void rejectsCsrfTokenInParameter() {
        BrowserSession browser = newSession();                                  // 새 브라우저 (진짜 내 토큰을 받아 둠)
        String identityVerificationId = browser.startVerification();            // 정상적으로 본인인증 시작 → 인증 요청이 세션에 남는다
        String signupJson = "{\"email\":\"" + email("param") + "\",\"password\":\"" + PASSWORD
                + "\",\"identityVerificationId\":\"" + identityVerificationId + "\"}";   // 가입 JSON을 직접 만든다 (토큰 보내는 방식을 바꿔야 해서)

        // postWithParameterToken: 토큰을 X-XSRF-TOKEN 헤더 없이 주소 뒤 ?_csrf=토큰 으로만 보낸다
        assertCsrfInvalid(browser.postWithParameterToken("/api/identity-verifications", null, browser.csrfToken()));   // 본인인증 시작이 403으로 막히는가?
        assertCsrfInvalid(browser.postWithParameterToken("/api/members", signupJson, browser.csrfToken()));                 // 가입도 403으로 막히는가?
        assertThat(testMemberCount()).isZero();                                 // 둘 다 막혀서 회원 0명인가?

        // 같은 토큰을 지정 헤더로 보내면 처리된다
        assertThat(browser.signup(email("param"), PASSWORD, identityVerificationId).status()).isEqualTo(201);   // 같은 토큰을 헤더로 보내면 가입되는가? (토큰 자체는 진짜였다는 증거)

        // 거절한다. API 약속이 "토큰은 X-XSRF-TOKEN 헤더로만 받는다"이기 때문
    }

    // Spring Security가 기본으로 만들어 주는 /logout이 살아 있으면 무엇이 사라질까?? -> 기본 로그아웃이 살아 있다면 무엇이 사라질까??
    @Test
    @DisplayName("기본 로그아웃 경로는 꺼져 있어, 유효한 CSRF로 POST /logout을 보내도 세션과 인증 요청이 남는다")
    void defaultLogoutIsDisabled() {
        BrowserSession browser = newSession();                                  // 새 브라우저 (토큰 받아 둠)
        String identityVerificationId = browser.startVerification();            // 본인인증 시작 → 세션에 인증 요청이 남는다

        browser.postWithToken("/logout", null, browser.csrfToken());                       // 올바른 토큰까지 붙여서 기본 로그아웃 주소를 호출한다 (응답은 보지 않는다)
        Result signup = browser.signup(email("logout"), PASSWORD, identityVerificationId);   // 그다음 원래 인증 요청 ID로 가입

        assertThat(signup.status()).isEqualTo(201);                                          // 가입되는가? (세션·토큰·인증 요청이 그대로 살아 있는가)

        // 세션이 통째로 무효화된다. 그러면 세션에 묶인 CSRF 토큰과 인증 요청이 같이 사라진다. 다음 가입은 토큰이 안 맞아 403이나 인증 요청이 없어 409로 실패
    }

    // 클라이언트가 형식을 잘못 보낸 걸 500(서버 고장)으로 답하면 무엇이 문제일까??
    @Test
    @DisplayName("유효한 CSRF로 지원하지 않는 Content-Type을 보내면 500이 아니라 415")
    void keepsClientErrorStatus() {
        BrowserSession browser = newSession();                                  // 새 브라우저 (토큰 받아 둠)

        Result result = browser.postWithContentType("/api/members", "email=a", "text/plain");   // 올바른 토큰은 붙이되, JSON이 아니라 text/plain으로 가입 요청

        assertThat(result.status()).isEqualTo(415);                             // 500이 아니라 415(지원하지 않는 형식)인가?
        assertThat(result.code()).isEqualTo("INVALID_INPUT");                   // 업무 코드는 입력 오류(INVALID_INPUT)인가?
        assertThat(testMemberCount()).isZero();                                 // 가입되지 않아 회원 0명인가?

        // 클라이언트 잘못은 4xx로 그대로 돌려준다. 500은 서버가 정말 고장 났을 때만 쓴다
        // 두 가지가 문제다. 운영 쪽에서는 서버 장애처럼 보여 모니터링 경보가 울리고 오류율 지표가 오염된다. 클라이언트 쪽에서는 자기 요청이 틀렸다는 걸 모르고 같은 요청을 계속 재시도한다.
    }

    // 인증 요청 ID를 32자 소문자 16진수로 만드는 이유는??
    @Test
    @DisplayName("본인인증 시작은 32자 소문자 16진수 ID와 경로를 주고, MOCK이면 storeId·channelKey가 null이다")
    void startsVerification() {
        BrowserSession browser = newSession();                                  // 새 브라우저 (토큰 받아 둠)

        Result start = browser.postWithToken("/api/identity-verifications", null, browser.csrfToken());   // 본인인증 시작 요청 (startVerification() 대신 직접 보내서 응답 전체를 본다)

        assertThat(start.status()).isEqualTo(201);                              // 201 Created인가?
        assertThat(start.body().path("data").path("identityVerificationId").asString()).matches("[0-9a-f]{32}");   // ID가 0~9, a~f로만 된 32글자인가?
        assertThat(start.body().path("data").path("authRoute").asString()).isEqualTo("MOCK");                       // 테스트 환경이라 인증 경로가 MOCK인가?
        assertThat(start.body().path("data").path("storeId").isNull()).isTrue();                                     // MOCK에서는 PortOne 상점 ID가 필요 없으니 null인가?
        assertThat(start.body().path("data").path("channelKey").isNull()).isTrue();                                  // PortOne 채널 키도 null인가?

        // SessionIdentityAttempts가 SecureRandom으로 만든 16바이트 난수를 16진수 문자열로 바꾼 값이다. 1바이트가 16진수 2글자라 32글자가 된다.
    }

    // 남의 세션 ID나 교체된 옛 ID로 가입하면, 외부 본인인증 조회까지 갈까??
    @Test
    @DisplayName("다른 세션의 ID와 교체된 옛 ID는 외부 조회 없이 409 IDENTITY_VERIFICATION_INVALID")
    void rejectsOtherSessionAndReplacedId() {
        BrowserSession browser = newSession();                                  // 내 브라우저
        BrowserSession other = newSession();                                    // 다른 사람 브라우저
        String otherId = other.startVerification();                             // 다른 사람 세션에서 발급된 ID
        String oldId = browser.startVerification();                             // 내 세션에서 처음 발급된 ID
        String newId = browser.startVerification();                             // 내 세션에서 다시 시작 → oldId는 newId로 교체된다 (세션에는 최신 하나만 남는다)

        Result otherSession = browser.signup(email("other"), PASSWORD, otherId);   // 내 브라우저로 남의 ID를 내밀면?
        Result replaced = browser.signup(email("old"), PASSWORD, oldId);           // 교체된 옛 ID를 내밀면?

        assertThat(otherSession.status()).isEqualTo(409);                       // 남의 ID는 409인가?
        assertThat(otherSession.code()).isEqualTo("IDENTITY_VERIFICATION_INVALID");
        assertThat(replaced.status()).isEqualTo(409);                           // 옛 ID도 409인가?
        assertThat(replaced.code()).isEqualTo("IDENTITY_VERIFICATION_INVALID");
        assertThat(stub.fetchCount()).isZero();                                 // 가짜 본인인증 업체가 한 번도 호출되지 않았는가?
        assertThat(testMemberCount()).isZero();                                 // 회원 0명인가?

        assertThat(browser.signup(email("new"), PASSWORD, newId).status()).isEqualTo(201);   // 최신 ID로는 가입되는가?

        //  0번. stub.fetchCount()는 가짜 업체가 호출된 횟수.
        // 왜 0번이어야 하나? -> 입 처리 순서가 비밀번호 규칙 → 세션의 인증 요청 확인 → 외부 조회 → 저장이다. 세션 확인은 내 서버 메모리만 보는 공짜 검사이고, 외부 조회는 네트워크를 타는 비싼 검사다(실제 PortOne은 호출 비용·시간·장애 가능성이 있다). 싼 검사로 걸러낼 수 있는 건 비싼 검사 전에 끝낸다.
    }

    // 딱 10분이 된 순간은 유효일까, 만료일까??
    @Test
    @DisplayName("발급 10분 뒤 정각에는 409로 거부하고, 1ms 전에는 가입할 수 있다")
    void expiresExactlyAtTenMinutes() {
        BrowserSession browser = newSession();                                  // 새 브라우저
        String expiredId = browser.startVerification();                         // 지금 시각에 인증 요청 발급 (만료 = 지금 + 10분)
        clock.advance(Duration.ofMinutes(10));                                  // 서버 시계를 정확히 10분 앞으로 돌린다 (실제로 10분 기다리지 않는다)

        Result expired = browser.signup(email("expired"), PASSWORD, expiredId); // 정각 10분에 가입 시도

        assertThat(expired.status()).isEqualTo(409);                            // 만료로 409인가?
        assertThat(expired.code()).isEqualTo("IDENTITY_VERIFICATION_INVALID");
        assertThat(stub.fetchCount()).isZero();                                          // 만료는 세션 확인에서 걸리니 외부 조회 0번인가?

        String validId = browser.startVerification();                                    // (돌린 시각 기준으로) 새 인증 요청 발급
        clock.advance(Duration.ofMinutes(10).minusMillis(1));                   // 이번엔 10분에서 1ms 모자라게 돌린다
        Result justBefore = browser.signup(email("before"), PASSWORD, validId); // 만료 1ms 전에 가입 시도

        assertThat(justBefore.status()).isEqualTo(201);                         // 아직 유효해서 가입되는가?

        // 만료! IdentityAttempt.isUsableAt이 now.isBefore(expiresAt)일 때만 쓸 수 있다고 판단한다. 정각은 "이전"이 아니니 만료!
    }

    // 가입은 됐는데 응답을 못 받아서 다시 누르면, 회원이 또 생길까??
    @Test
    @DisplayName("성공 응답을 받지 못해 같은 ID로 다시 보내면 409 IDENTITY_VERIFICATION_INVALID, 회원은 1명")
    void rejectsResubmitOfConsumedId() {
        BrowserSession browser = newSession();                                  // 새 브라우저
        String identityVerificationId = browser.startVerification();            // 본인인증 시작
        browser.signup(email("resubmit"), PASSWORD, identityVerificationId);    // 첫 가입 (성공했지만 손님은 응답을 못 받았다고 가정해 결과를 보지 않는다)

        Result again = browser.signup(email("resubmit"), PASSWORD, identityVerificationId);   // 같은 내용으로 다시 누른다

        assertThat(again.status()).isEqualTo(409);                              // 두 번째는 409인가?
        assertThat(again.code()).isEqualTo("IDENTITY_VERIFICATION_INVALID");    // 이메일 중복이 아니라 "인증 요청이 이미 쓰였음"으로 막혔는가?
        assertThat(testMemberCount()).isEqualTo(1);                             // 회원은 여전히 1명인가?

        // 회원은 또 안 생긴다. 첫 가입이 커밋에 성공한 직후 인증 요청을 소비했기 때문에, 두 번째 요청은 세션 확인 단계에서 바로 409로 끝
    }

    // 새로 본인인증까지 마쳤는데도 두 번째 계정을 막는 마지막 장치는 뭘까??
    @Test
    @DisplayName("새 인증을 마쳐도 DI가 같거나 이메일이 같으면 409 MEMBER_ALREADY_EXISTS, 신규 0명")
    void rejectsDuplicateDiOrEmail() {
        stub.willReturn(StubIdentityProvider.identity("DI-EXISTING", "기존회원"));   // 가짜 업체: "이 사람은 DI-EXISTING"
        BrowserSession first = newSession();
        first.signup(email("existing"), PASSWORD, first.startVerification());        // 기존 회원 1명을 먼저 만든다 (existing@signup.test)

        // 같은 사람, 새 인증, 새 이메일
        BrowserSession samePerson = newSession();                                             // 같은 사람이 새 브라우저로
        Result sameDi = samePerson.signup(email("another"), PASSWORD, samePerson.startVerification());   // 새 인증(같은 DI) + 다른 이메일로 가입

        // 다른 사람, 새 인증, 기존 이메일
        stub.willReturn(StubIdentityProvider.identity("DI-NEWCOMER", "새회원"));     // 가짜 업체: 이번엔 다른 사람
        BrowserSession newcomer = newSession();
        Result sameEmail = newcomer.signup(email("existing"), PASSWORD, newcomer.startVerification());   // 다른 사람인데 이미 쓰는 이메일로 가입

        assertThat(sameDi.status()).isEqualTo(409);                             // 같은 사람(DI)이면 409인가?
        assertThat(sameDi.code()).isEqualTo("MEMBER_ALREADY_EXISTS");
        assertThat(sameEmail.status()).isEqualTo(409);                          // 같은 이메일이면 409인가?
        assertThat(sameEmail.code()).isEqualTo("MEMBER_ALREADY_EXISTS");
        assertThat(testMemberCount()).isEqualTo(1);                             // 처음 회원 1명만 남아 있는가?

        // DB의 유일 키(UNIQUE) 두 개다. member_u2는 di_hash, member u1은 email이 겹치지 못하게 막는다(Flyway V1에서 만듬)
    }

    // 저장 단계에서 실패하면 인증 요청은 사라질까, 남을까??
    @Test
    @DisplayName("이메일 충돌로 저장이 롤백되면 인증 요청은 남아 있어, 같은 ID로 이메일만 고쳐 가입할 수 있다")
    void keepsAttemptAfterDuplicateEmail() {
        stub.willReturn(StubIdentityProvider.identity("DI-OWNER", "이메일주인"));    // 이메일 주인
        BrowserSession owner = newSession();
        owner.signup(email("taken"), PASSWORD, owner.startVerification());           // taken@signup.test를 먼저 차지한다

        stub.willReturn(StubIdentityProvider.identity("DI-SECOND", "두번째회원"));   // 다른 사람
        BrowserSession browser = newSession();
        String identityVerificationId = browser.startVerification();                          // 본인인증 시작
        Result conflict = browser.signup(email("taken"), PASSWORD, identityVerificationId);   // 남의 이메일로 가입 → 저장 단계에서 충돌
        int countAfterConflict = testMemberCount();                                           // 충돌 직후 회원 수를 기록해 둔다
        Result retry = browser.signup(email("fixed"), PASSWORD, identityVerificationId);      // 같은 인증 요청 ID로 이메일만 고쳐서 다시

        assertThat(conflict.status()).isEqualTo(409);                           // 충돌은 409인가?
        assertThat(conflict.code()).isEqualTo("MEMBER_ALREADY_EXISTS");
        assertThat(countAfterConflict).isEqualTo(1);                            // 충돌 때 아무것도 저장되지 않아 주인 1명뿐인가? (롤백)
        assertThat(retry.status()).isEqualTo(201);                              // 같은 ID로 다시 가입되는가? (인증 요청이 살아 있었는가)
        assertThat(testMemberCount()).isEqualTo(2);                             // 주인 + 나 = 2명인가?

        // 남는다. 저장이 롤백되면 인증 요청은 소비하지 않는다.
    }

    // 본인인증 결과가 무효인데 MOCK으로 대신 가입시키면 왜 안 될까??
    @Test
    @DisplayName("인증 결과가 무효면 409, 신규 0명")
    void rejectsInvalidVerificationResult() {
        BrowserSession browser = newSession();
        String identityVerificationId = browser.startVerification();                     // 본인인증 시작
        stub.willFail(new BusinessException(ErrorCode.IDENTITY_VERIFICATION_INVALID));   // 가짜 업체가 "이 인증은 무효"라고 답하게 한다 (인증 미완료, 정보 누락 등)

        Result result = browser.signup(email("invalid"), PASSWORD, identityVerificationId);   // 가입 시도

        assertThat(result.status()).isEqualTo(409);                             // 409인가?
        assertThat(result.code()).isEqualTo("IDENTITY_VERIFICATION_INVALID");   // 본인인증 무효 코드인가?
        assertThat(testMemberCount()).isZero();                                          // 회원 0명인가?

        // 본인 확인이 안 된 사람이 계정을 만들게 된다. 그러면 1인 1계정 정책이 통째로 무너진다. 그래서 실패를 다른 경로로 우회하지 않고 그대로 거절한다.
    }

    // 외부 장애 때 409가 아니라 503을 주는 이유는??
    @Test
    @DisplayName("조회 장애는 503이고 신규 0명, 장애가 풀리면 같은 유효 ID로 가입할 수 있다")
    void recoversAfterProviderOutage() {
        BrowserSession browser = newSession();
        String identityVerificationId = browser.startVerification();                     // 본인인증 시작
        stub.willFail(new BusinessException(ErrorCode.IDENTITY_PROVIDER_UNAVAILABLE));   // 가짜 업체가 "지금 응답 불가(장애)"로 실패하게 한다

        Result outage = browser.signup(email("outage"), PASSWORD, identityVerificationId);   // 장애 중 가입 시도
        int countDuringOutage = testMemberCount();                                                   // 장애 중 회원 수 기록
        stub.willFail(null);                                                                  // 장애 해제 (null = 더 이상 실패하지 않음)
        Result recovered = browser.signup(email("outage"), PASSWORD, identityVerificationId);  // 같은 ID로 다시 시도

        assertThat(outage.status()).isEqualTo(503);                                          // 장애 때 503인가?
        assertThat(outage.code()).isEqualTo("IDENTITY_PROVIDER_UNAVAILABLE");
        assertThat(countDuringOutage).isZero();                                          // 장애 중엔 아무도 저장되지 않았는가?
        assertThat(recovered.status()).isEqualTo(201);                          // 복구 뒤 같은 ID로 가입되는가?
        assertThat(testMemberCount()).isEqualTo(1);                             // 회원 1명인가?

        // 손님 잘못이 아니라 "지금은 확인할 수 없음"이기 때문
        // 장애를 409로 주면 손님은 멀쩡한 인증을 버리고 다시 인증하러 간다. 그런데 장애 중이니 또 실패한다. 503으로 구분해야 화면이 올바르게 안내할 수 있다
        // 장애 중에는 저장까지 가지 않으니 인증 요청이 그대로 남는다. 그래서 복구 뒤 같은 ID로 바로 가입된다.
    }

    // 예상 못 한 예외의 메시지를 응답에 그대로 보여 주면 무엇이 문제일까??
    @Test
    @DisplayName("예상하지 못한 오류는 500 INTERNAL_ERROR(원문 비노출), 인증 요청은 남아 같은 ID로 다시 가입할 수 있다")
    void respondsInternalErrorWithoutDetails() {
        BrowserSession browser = newSession();
        String identityVerificationId = browser.startVerification();           // 본인인증 시작
        stub.willFail(new IllegalStateException("secret-internal-detail"));     // 우리가 예상하지 못한 종류의 예외를 터뜨린다 (메시지에 내부 정보가 있다고 가정)

        Result result = browser.signup(email("internal"), PASSWORD, identityVerificationId);   // 가입 시도

        assertThat(result.status()).isEqualTo(500);                             // 500인가?
        assertThat(result.code()).isEqualTo("INTERNAL_ERROR");                  // 업무 코드가 INTERNAL_ERROR인가?
        assertThat(result.body().path("errors").isArray()).isTrue();            // errors는 배열 모양을 유지하는가? (공통 오류 형식)
        assertThat(result.body().path("errors").size()).isZero();               // 그런데 내용은 비어 있는가? (아무 정보도 안 준다)
        assertThat(result.body().toString()).doesNotContain("secret-internal-detail");   // 응답 어디에도 예외 메시지 원문이 없는가?
        assertThat(testMemberCount()).isZero();                                 // 회원 0명인가?

        stub.willFail(null);                                                    // 오류 원인을 없앤다
        Result retry = browser.signup(email("internal"), PASSWORD, identityVerificationId);   // 같은 ID로 다시
        assertThat(retry.status()).isEqualTo(201);                              // 가입되는가? (500 뒤에도 인증 요청이 남았는가)
        assertThat(testMemberCount()).isEqualTo(1);                             // 회원 1명인가?

        // SQL 문장, 테이블·클래스 이름, 서버 경로, 라이브러리 버전 같은 내부 구조가 서버를 악용하려는 공격자에게 노출된다. 공격자는 그 정보로 다음 공격을 설계한다
    }

    private void assertCsrfInvalid(Result result) {
        assertThat(result.status()).isEqualTo(403);
        assertThat(result.body().path("success").asBoolean()).isFalse();
        assertThat(result.code()).isEqualTo("CSRF_INVALID");
        assertThat(result.body().path("errors").isArray()).isTrue();
        assertThat(result.body().path("timestamp").asString()).isNotBlank();
    }

    private void assertInvalidInput(Result result, String field) {
        assertThat(result.status()).isEqualTo(400);
        assertThat(result.code()).isEqualTo("INVALID_INPUT");
        assertThat(result.body().path("errors").toString()).contains("\"field\":\"" + field + "\"");
    }
}