package io.github.kift.common.security.handler;

import io.github.kift.common.web.exception.ErrorCode;
import io.github.kift.common.web.response.ApiResponse;
import io.github.kift.common.web.response.ErrorResponse;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 필터 단계(DispatcherServlet 이전)에서는 GlobalExceptionHandler 가 동작하지 않으므로,
 * 여기서 직접 공통 포맷(ApiResponse)으로 응답을 쓴다.
 */
@RequiredArgsConstructor
public class SecurityResponseWriter {

    private final ObjectMapper objectMapper;

    public void writeError(HttpServletResponse response, ErrorCode errorCode) throws IOException {
        write(response, errorCode.status(), ApiResponse.fail(ErrorResponse.of(errorCode)));
    }

    public void write(HttpServletResponse response, HttpStatus status, ApiResponse<?> body) throws IOException {
        if (response.isCommitted()) {
            return;
        }
        response.setStatus(status.value());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }
}
