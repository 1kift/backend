package io.github.kift.server.api.auth.filter;

import io.github.kift.common.security.jwt.JWTUtil;
import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.entity.UserRole;
import io.github.kift.server.api.auth.userdetails.CustomUserDetails;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import io.github.kift.server.api.auth.dto.LoginRequest;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

public class JWTAuthenticationFilter extends UsernamePasswordAuthenticationFilter {

    private final JWTUtil jwtUtil;
    private final ObjectMapper objectMapper;

    public JWTAuthenticationFilter(AuthenticationManager authenticationManager,
                                   JWTUtil jwtUtil,
                                   ObjectMapper objectMapper) {

        super(authenticationManager);
        this.jwtUtil = jwtUtil;
        this.objectMapper = objectMapper;
        this.setFilterProcessesUrl("/api/v1/auth/login");
        this.setUsernameParameter("email");
        this.setPasswordParameter("password");
    }

    // 기본 구현은 form 파라미터(request.getParameter)만 읽으므로, JSON body 를 직접 읽도록 재정의
    @Override
    public Authentication attemptAuthentication(HttpServletRequest request, HttpServletResponse response)
            throws AuthenticationException {

        if (!"POST".equals(request.getMethod())) {
            throw new AuthenticationServiceException("Authentication method not supported: " + request.getMethod());
        }

        LoginRequest loginRequest;
        try {
            loginRequest = objectMapper.readValue(request.getInputStream(), LoginRequest.class);
        } catch (Exception e) {
            throw new BadCredentialsException("잘못된 로그인 요청 형식입니다.");
        }

        String email = (loginRequest.email() != null) ? loginRequest.email().trim() : "";
        String password = (loginRequest.password() != null) ? loginRequest.password() : "";

        UsernamePasswordAuthenticationToken authRequest =
                UsernamePasswordAuthenticationToken.unauthenticated(email, password);
        setDetails(request, authRequest);

        return getAuthenticationManager().authenticate(authRequest);
    }

    @Override
    protected void successfulAuthentication(HttpServletRequest request,
                                            HttpServletResponse response,
                                            FilterChain chain,
                                            Authentication authResult) throws IOException, ServletException {

        Map<String, String> result = new HashMap<>();

        CustomUserDetails userDetails = (CustomUserDetails) authResult.getPrincipal();
        UserEntity user = userDetails.getUser();
        String role = (user.getRole() != null) ? user.getRole().name() : UserRole.USER.name();
        String accessToken = jwtUtil.createAccessToken(user.getEmail(), user.getName(), role);

        result.put("accessToken", accessToken);
        handleResult(response, result, HttpStatus.OK);
    }

    private void handleResult(HttpServletResponse response, Map<String, String> data, HttpStatus status) {
        response.setContentType(MediaType.APPLICATION_JSON_VALUE + ";charset=UTF-8");
        try {
            String jsonResponse = objectMapper.writeValueAsString(data);
            response.setStatus(status.value());
            response.getWriter().write(jsonResponse);
        } catch (IOException e) {
            response.setStatus(HttpStatus.INTERNAL_SERVER_ERROR.value());
        }
    }

    @Override
    protected void unsuccessfulAuthentication(HttpServletRequest request,
                                              HttpServletResponse response,
                                              AuthenticationException failed) throws IOException, ServletException {

        throw failed;
    }
}
