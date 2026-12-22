package io.github.kift.server.api.auth.filter;

import io.github.kift.common.web.exception.CommonErrorCode;
import io.github.kift.common.web.response.ApiResponse;
import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.server.api.auth.dto.LoginRequest;
import io.github.kift.server.api.auth.exception.SecurityErrorCode;
import io.github.kift.server.api.auth.handler.SecurityResponseWriter;
import io.github.kift.server.api.auth.service.AuthTokenService;
import io.github.kift.server.api.auth.userdetails.CustomUserDetails;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.transaction.TransactionException;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;

/**
 * POST /api/v1/auth/login 요청(JSON body)을 받아 인증하고 access 토큰과 refresh 토큰을 발급한다.
 * 성공/실패 응답 모두 ApiResponse 포맷으로 직접 쓴다. (필터 단계라 GlobalExceptionHandler 가 동작하지 않음)
 */
@Slf4j
public class JWTAuthenticationFilter extends UsernamePasswordAuthenticationFilter {

    public static final String LOGIN_URL = "/api/v1/auth/login";

    private final AuthTokenService authTokenService;
    private final ObjectMapper objectMapper;
    private final SecurityResponseWriter responseWriter;

    public JWTAuthenticationFilter(AuthenticationManager authenticationManager,
                                   AuthTokenService authTokenService,
                                   ObjectMapper objectMapper,
                                   SecurityResponseWriter responseWriter) {

        super(authenticationManager);
        this.authTokenService = authTokenService;
        this.objectMapper = objectMapper;
        this.responseWriter = responseWriter;
        // POST 만 이 필터가 처리한다. 다른 메서드는 일반 요청처럼 흘러가서 405 등으로 응답된다.
        this.setRequiresAuthenticationRequestMatcher(
                PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, LOGIN_URL));
    }

    // 기본 구현은 form 파라미터(request.getParameter)만 읽으므로, JSON body 를 직접 읽도록 재정의
    @Override
    public Authentication attemptAuthentication(HttpServletRequest request, HttpServletResponse response)
            throws AuthenticationException {

        LoginRequest loginRequest;
        try {
            loginRequest = objectMapper.readValue(request.getInputStream(), LoginRequest.class);
        } catch (Exception e) {
            throw new InvalidLoginRequestException(e);
        }

        if (loginRequest == null || isBlank(loginRequest.email()) || isBlank(loginRequest.password())) {
            throw new InvalidLoginRequestException(null);
        }

        UsernamePasswordAuthenticationToken authRequest =
                UsernamePasswordAuthenticationToken.unauthenticated(loginRequest.email().trim(), loginRequest.password());
        setDetails(request, authRequest);

        return getAuthenticationManager().authenticate(authRequest);
    }

    @Override
    protected void successfulAuthentication(HttpServletRequest request,
                                            HttpServletResponse response,
                                            FilterChain chain,
                                            Authentication authResult) throws IOException {

        UserEntity user = ((CustomUserDetails) authResult.getPrincipal()).getUser();
        try {
            responseWriter.write(response, HttpStatus.OK, ApiResponse.ok(authTokenService.issueOnLogin(user)));
        } catch (DataAccessException | TransactionException e) {
            // 로그인 필터는 MVC 예외 처리 바깥에 있다. 저장에 실패한 토큰은 반환하지 않는다.
            log.error("로그인 토큰 저장 실패 ({})", e.getClass().getSimpleName());
            responseWriter.writeError(response, CommonErrorCode.INTERNAL_ERROR);
        }
    }

    @Override
    protected void unsuccessfulAuthentication(HttpServletRequest request,
                                              HttpServletResponse response,
                                              AuthenticationException failed) throws IOException {

        if (failed instanceof InvalidLoginRequestException) {
            responseWriter.writeError(response, SecurityErrorCode.INVALID_LOGIN_REQUEST);
            return;
        }

        // DB 장애 등 사용자 조회 중 내부 오류. 로그인 실패(401)로 가리지 않고 500 으로 응답한다.
        // (에러 로그는 AbstractAuthenticationProcessingFilter 가 이미 남긴다)
        if (failed instanceof InternalAuthenticationServiceException) {
            responseWriter.writeError(response, CommonErrorCode.INTERNAL_ERROR);
            return;
        }

        // 계정 존재 여부가 드러나지 않도록 실패 사유와 관계없이 같은 메시지로 응답한다.
        log.debug("로그인 실패 : {}", failed.getClass().getSimpleName());
        responseWriter.writeError(response, SecurityErrorCode.LOGIN_FAILED);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /** 로그인 요청 body 를 읽을 수 없거나 필수값이 비어 있을 때. 400 으로 응답한다. */
    static class InvalidLoginRequestException extends AuthenticationServiceException {
        InvalidLoginRequestException(Throwable cause) {
            super("잘못된 로그인 요청 형식입니다.", cause);
        }
    }
}
