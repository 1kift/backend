package io.github.kift.server.api.auth.filter;

import io.github.kift.common.jwt.JWTUtil;
import io.github.kift.server.api.auth.exception.SecurityErrorCode;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Authorization: Bearer 토큰을 검증해서 SecurityContext 에 인증 정보를 넣는다.
 *
 * 검증에 실패해도 여기서 바로 에러 응답을 쓰지 않는다. 인증 없이 다음 필터로 넘기고, 실패 사유만 request attribute 에 남긴다.
 * - permitAll 경로(로그인, 회원가입)는 만료된 토큰이 헤더에 남아 있어도 정상 동작한다.
 * - 인증이 필요한 경로는 AuthorizationFilter 가 막고, JwtAuthenticationEntryPoint 가 남겨진 사유로 401 을 응답한다.
 *
 * 이 필터는 일부러 Bean 으로 등록하지 않는다.
 * Filter 를 Bean 으로 등록하면 Spring Boot 가 서블릿 필터로도 자동 등록해서
 * Security 필터 체인 밖에서 한 번 더 실행되기 때문. SecurityConfig 에서 new 로 생성해서 넣는다.
 */
@Slf4j
@RequiredArgsConstructor
public class JWTVerificationFilter extends OncePerRequestFilter {

    public static final String AUTH_ERROR_ATTRIBUTE = JWTVerificationFilter.class.getName() + ".AUTH_ERROR";

    private static final String BEARER_PREFIX = "Bearer ";

    private final JWTUtil jwtUtil;
    private final UserDetailsService userDetailsService; // CustomUserDetailsService

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        String token = extractToken(request);

        if (token != null) {
            authenticate(request, token);
        }

        filterChain.doFilter(request, response);
    }

    private void authenticate(HttpServletRequest request, String token) {
        try {
            Claims claims = jwtUtil.parseAccessToken(token);
            // 권한은 토큰의 role 이 아니라 DB 에서 다시 읽는다 (탈퇴/권한 변경이 즉시 반영되도록)
            UserDetails userDetails = userDetailsService.loadUserByUsername(claims.getSubject());

            UsernamePasswordAuthenticationToken authentication = UsernamePasswordAuthenticationToken.authenticated(
                    userDetails, null, userDetails.getAuthorities());

            SecurityContext context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(authentication);
            SecurityContextHolder.setContext(context);

        } catch (ExpiredJwtException e) {
            log.debug("만료된 토큰 : {}", request.getRequestURI());
            request.setAttribute(AUTH_ERROR_ATTRIBUTE, SecurityErrorCode.TOKEN_EXPIRED);
        } catch (JwtException | IllegalArgumentException e) {
            log.debug("유효하지 않은 토큰 : {}, {}", request.getRequestURI(), e.getMessage());
            request.setAttribute(AUTH_ERROR_ATTRIBUTE, SecurityErrorCode.INVALID_TOKEN);
        } catch (UsernameNotFoundException e) {
            log.debug("토큰의 사용자가 존재하지 않음 : {}", request.getRequestURI());
            request.setAttribute(AUTH_ERROR_ATTRIBUTE, SecurityErrorCode.INVALID_TOKEN);
        }
    }

    private String extractToken(HttpServletRequest request) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);

        if (header != null && header.startsWith(BEARER_PREFIX)) {
            return header.substring(BEARER_PREFIX.length()).trim();
        }
        return null;
    }
}
