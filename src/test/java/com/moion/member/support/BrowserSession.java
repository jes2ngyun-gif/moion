package com.moion.member.support;

import java.io.IOException;
import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

// 브라우저 한 개를 흉내 낸다. 세션 쿠키를 보관하고, 받은 CSRF 토큰을 다음 요청 헤더에 넣는다
// 실제 내장 서버에 요청하므로 세션 잠금 객체 등록과 CSRF 필터가 운영과 같게 동작한다
public class BrowserSession {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final String baseUrl;
    private final HttpClient httpClient;
    // 쿠키 보관함을 필드로 둔다. 테스트가 현재 JSESSIONID 값을 읽어 로그인 전후를 비교한다
    private final CookieManager cookies = new CookieManager();
    private String csrfToken;
    // 가장 최근 응답의 Set-Cookie 헤더에서 읽은 결과 두 가지
    private boolean clearedSessionCookie;
    private boolean httpOnlySessionCookie;

    public BrowserSession(int port) {
        this.baseUrl = "http://localhost:" + port;
        this.httpClient = HttpClient.newBuilder().cookieHandler(cookies).build();
    }

    public Result fetchCsrf() {
        Result result = send(HttpRequest.newBuilder(URI.create(baseUrl + "/api/auth/csrf")).GET());
        if (result.status() == 200) {
            csrfToken = result.body().path("data").path("token").asString();
        }
        return result;
    }

    public String csrfToken() {
        return csrfToken;
    }

    // 로그인 요청. 마지막으로 받은 CSRF 토큰을 헤더에 넣는다
    public Result login(String email, String password) {
        return postWithToken("/api/auth/login",
                "{\"email\":" + quote(email) + ",\"password\":" + quote(password) + "}", csrfToken);
    }

    // 지금 보관 중인(만료되지 않은) 세션 쿠키 값. 없으면 null
    public String sessionId() {
        return cookies.getCookieStore().getCookies().stream()
                .filter(cookie -> "JSESSIONID".equals(cookie.getName()) && !cookie.hasExpired())
                .map(java.net.HttpCookie::getValue)
                .findFirst().orElse(null);
    }
    // 최근 응답의 JSESSIONID 쿠키를 만료시켰는지?
    public boolean clearedSessionCookie() {
        return clearedSessionCookie;
    }

    // 최근 응답의 JSESSIONID 쿠키에 HttpOnly와 SameSite=Lax가 붙었는지??
    public boolean httpOnlySessionCookie() {
        return httpOnlySessionCookie;
    }

    // 이전 쿠키를 별도 브라우저로 재전송한다. 현재 쿠키 저장소는 변경하지 않는다.
    public Result replay(String path, String sessionId) {
        // 쿠키 보관함이 없는 새 클라이언트에 예전 세션 ID를 직접 넣어 보낸다(쿠키 값을 복사해 간 상황을 흉내 낸다)
        try (HttpClient client = HttpClient.newHttpClient()) {
            return send(HttpRequest.newBuilder(URI.create(baseUrl + path))
                    .header("Cookie", "JSESSIONID=" + sessionId).GET(), client);
        }
    }

    // 본인인증 시작. 성공하면 발급된 요청 ID를 돌려준다
    public String startVerification() {
        Result result = postWithToken("/api/identity-verifications", null, csrfToken);
        if (result.status() != 201) {
            throw new IllegalStateException("본인인증 시작 실패: " + result.status() + " " + result.body());
        }
        return result.body().path("data").path("identityVerificationId").asString();
    }

    public Result signup(String email, String password, String identityVerificationId) {
        String json = "{\"email\":" + quote(email) + ",\"password\":" + quote(password)
                + ",\"identityVerificationId\":" + quote(identityVerificationId) + "}";
        return postWithToken("/api/members", json, csrfToken);
    }

    // 토큰을 직접 정해 보낸다. token이 null이면 헤더를 넣지 않는다
    public Result postWithToken(String path, String json, String token) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path));
        if (json == null) {
            builder.POST(HttpRequest.BodyPublishers.noBody());
        } else {
            builder.header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json));
        }
        if (token != null) {
            builder.header("X-XSRF-TOKEN", token);
        }
        return send(builder);
    }

    // PUT 요청. token이 null이면 헤더를 넣지 않는다
    public Result putWithToken(String path, String json, String token) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(json));
        if (token != null) {
            builder.header("X-XSRF-TOKEN", token);
        }
        return send(builder);
    }

    // 본문 없는 DELETE 요청. token이 null이면 헤더를 넣지 않는다
    public Result deleteWithToken(String path, String token) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path)).DELETE();
        if (token != null) {
            builder.header("X-XSRF-TOKEN", token);
        }
        return send(builder);
    }

    // 유효한 CSRF 헤더와 함께 본문이 있는 DELETE를 보낸다. 서버가 본문을 무시하는지 볼 때 쓴다
    public Result deleteWithBody(String path, String body, String contentType) {
        return send(HttpRequest.newBuilder(URI.create(baseUrl + path))
                .header("Content-Type", contentType)
                .header("X-XSRF-TOKEN", csrfToken)
                .method("DELETE", HttpRequest.BodyPublishers.ofString(body)));
    }

    // 토큰을 헤더가 아니라 요청 파라미터(_csrf)로만 보낸다
    public Result postWithParameterToken(String path, String json, String token) {
        String url = baseUrl + path + "?_csrf=" + URLEncoder.encode(token, StandardCharsets.UTF_8);
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url));
        if (json == null) {
            builder.POST(HttpRequest.BodyPublishers.noBody());
        } else {
            builder.header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json));
        }
        return send(builder);
    }

    // 유효한 CSRF 헤더와 함께 원하는 Content-Type으로 보낸다
    public Result postWithContentType(String path, String body, String contentType) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .header("Content-Type", contentType)
                .header("X-XSRF-TOKEN", csrfToken)
                .POST(HttpRequest.BodyPublishers.ofString(body));
        return send(builder);
    }

    public Result get(String path) {
        return send(HttpRequest.newBuilder(URI.create(baseUrl + path)).GET());
    }

    private Result send(HttpRequest.Builder builder) {
        return send(builder, httpClient);
    }

    private Result send(HttpRequest.Builder builder, HttpClient client) {
        try {
            HttpResponse<String> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            // 쿠키 만료는 서버에 따라 Max-Age=0 또는 과거 날짜의 Expires로 표현한다. 두 표현을 모두 인정하고 실제로 만료된 쿠키인지도 확인한다
            var values = response.headers().allValues("Set-Cookie");
            clearedSessionCookie = values.stream().anyMatch(value ->
                    value.startsWith("JSESSIONID=") && value.contains("Path=/")
            && (value.contains("Max-Age=0") || value.contains("Expires="))
            && java.net.HttpCookie.parse(value).stream().anyMatch(java.net.HttpCookie::hasExpired));
            httpOnlySessionCookie = values.stream().anyMatch(value ->
                    value.startsWith("JSESSIONID=") && value.contains("HttpOnly") && value.contains("SameSite=Lax"));
            JsonNode body = readBody(response.body());
            String cacheControl = response.headers().firstValue("Cache-Control").orElse("");
            return new Result(response.statusCode(), body, cacheControl);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    // 보안 필터가 본문 없이 응답하는 경우(예: 403)에도 테스트가 상태 코드를 읽을 수 있게 한다
    private static JsonNode readBody(String body) {
        if (body == null || body.isBlank()) {
            return JSON.createObjectNode();
        }
        try {
            return JSON.readTree(body);
        } catch (JacksonException e) {
            return JSON.createObjectNode();
        }
    }

    private static String quote(String value) {
        if (value == null) {
            return "null";
        }
        return JSON.writeValueAsString(value);
    }

    public record Result(int status, JsonNode body, String cacheControl) {

        public String code() {
            return body.path("code").asString();
        }
    }
}
