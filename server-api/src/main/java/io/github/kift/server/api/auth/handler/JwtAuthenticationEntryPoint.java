package io.github.kift.server.api.auth.handler;

import io.github.kift.common.web.exception.CommonErrorCode;
import io.github.kift.common.web.exception.ErrorCode;
import io.github.kift.server.api.auth.filter.JWTVerificationFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;

import java.io.IOException;

/**
 * 인증이 필요한 요청에 인증 정보가 없을 때 401 을 응답한다.
 * 토큰이 있었는데 검증에 실패했다면 {@link JWTVerificationFilter} 가 남긴 사유(TOKEN_EXPIRED / INVALID_TOKEN)를 응답한다.
 */
@RequiredArgsConstructor
public class JwtAuthenticationEntryPoint implements AuthenticationEntryPoint {

    private final SecurityResponseWriter responseWriter;

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
                         AuthenticationException authException) throws IOException {

        ErrorCode errorCode = (request.getAttribute(JWTVerificationFilter.AUTH_ERROR_ATTRIBUTE) instanceof ErrorCode code)
                ? code
                : CommonErrorCode.UNAUTHORIZED;

        responseWriter.writeError(response, errorCode);
    }
}
