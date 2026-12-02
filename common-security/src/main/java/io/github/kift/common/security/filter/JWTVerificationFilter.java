package io.github.kift.common.security.filter;

import io.github.kift.common.security.exception.SecurityErrorCode;
import io.github.kift.common.security.jwt.JWTUtil;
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
 */
@Slf4j
@RequiredArgsConstructor
public class JWTVerificationFilter extends OncePerRequestFilter {

    public static final String AUTH_ERROR_ATTRIBUTE = JWTVerificationFilter.class.getName() + ".AUTH_ERROR";

    private static final String BEARER_PREFIX = "Bearer ";

    private final JWTUtil jwtUtil;
    private final UserDetailsService userDetailsService; // 구현체(CustomUserDetailsService)는 각 서버가 제공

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
