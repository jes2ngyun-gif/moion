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
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.access.AccessDeniedHandlerImpl;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

// CSRF 검사는 컨트롤러 앞 필터에서 실패하므로 @RestControllerAdvice가 받지 못한다
// 여기서 CSRF 실패만 공통 오류 JSON 403 CSRF_INVALID로 바꾼다
@Component
public class CsrfAccessDeniedHandler implements AccessDeniedHandler {

    private final JsonMapper jsonMapper;
    private final Clock clock;
    private final AccessDeniedHandler defaultHandler = new AccessDeniedHandlerImpl();

    public CsrfAccessDeniedHandler(JsonMapper jsonMapper, Clock clock) {
        this.jsonMapper = jsonMapper;
        this.clock = clock;
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       AccessDeniedException accessDeniedException) throws IOException, jakarta.servlet.ServletException {
        if (!(accessDeniedException instanceof CsrfException)) {
            defaultHandler.handle(request, response, accessDeniedException);
            return;
        }
        ApiErrorResponse body = ApiErrorResponse.of(ErrorCode.CSRF_INVALID, List.of(), OffsetDateTime.now(clock));
        response.setStatus(ErrorCode.CSRF_INVALID.getStatus().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        jsonMapper.writeValue(response.getOutputStream(), body);
    }
}