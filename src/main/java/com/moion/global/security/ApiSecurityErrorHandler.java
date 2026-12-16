package com.moion.global.security;

import com.moion.global.api.ApiErrorResponse;
import com.moion.global.api.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

// Spring Security 필터는 컨트롤러보다 앞에서 동작한다. 여기서 거부된 요청은 @RestControllerAdvice까지 가지 못한다
// 필터에서 끝난 요청도 MVC와 같은 오류 형식을 사용한다.
// AuthenticationEntryPoint: 로그인이 필요한데 로그인하지 않은 요청을 받는다
// AccessDeniedHandler: CSRF 실패, 그리고 요청자는 확인됐지만 허용되지 않은 요청을 받는다
@Component
public class ApiSecurityErrorHandler implements AuthenticationEntryPoint, AccessDeniedHandler {

    // /api/** 요청에만 JSON 오류 본문을 쓴다. 그 밖의 경로(정적 파일 등)는 본문 없이 403만 보낸다
    private static final PathPatternRequestMatcher API =
            PathPatternRequestMatcher.withDefaults().matcher("/api/**");
    private final JsonMapper jsonMapper;
    private final Clock clock;

    public ApiSecurityErrorHandler(JsonMapper jsonMapper, Clock clock) {
        this.jsonMapper = jsonMapper;
        this.clock = clock;
    }

    // 로그인 없이 보호 경로에 온 요청. 로그인 화면으로 보내지 않고 401 JSON으로 답한다
    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
                         AuthenticationException exception) throws IOException {
        if (API.matches(request)) {
            write(response, ErrorCode.AUTH_REQUIRED);
        } else {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        }
    }

    // 거부된 요청. CSRF 실패인지 먼저 구분한다(CsrfException도 AccessDeniedException의 한 종류다)
    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       AccessDeniedException exception) throws IOException {
        if (exception instanceof CsrfException) {
            write(response, ErrorCode.CSRF_INVALID);
        } else if (API.matches(request)) {
            write(response, ErrorCode.ACCESS_DENIED);
        } else {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        }
    }

    // ApiExceptionHandler와 같은 형식, 같은 Clock으로 오류 JSON을 쓴다
    private void write(HttpServletResponse response, ErrorCode code) throws IOException {
        ApiErrorResponse body = ApiErrorResponse.of(code, List.of(), OffsetDateTime.now(clock));
        response.setStatus(code.getStatus().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        jsonMapper.writeValue(response.getOutputStream(), body);
    }
}
