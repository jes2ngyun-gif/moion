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
    private String csrfToken;

    public BrowserSession(int port) {
        this.baseUrl = "http://localhost:" + port;
        this.httpClient = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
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
        try {
            HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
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