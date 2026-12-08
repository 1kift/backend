package io.github.kift.server.chat.security;

import io.github.kift.common.jwt.JWTUtil;
import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.common.web.exception.CommonErrorCode;
import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.entity.UserRole;
import io.github.kift.domain.user.repository.UserRepository;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

@Component
@RequiredArgsConstructor
public class ChatAdminAuthInterceptor implements HandlerInterceptor {

    public static final String ADMIN_ID = "kift.chat.auth.adminId";
    private static final String BEARER = "Bearer ";

    private final JWTUtil jwtUtil;
    private final UserRepository members;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || !header.startsWith(BEARER)) {
            throw new BusinessException(CommonErrorCode.UNAUTHORIZED);
        }
        String email;
        try {
            var claims = jwtUtil.parseAccessToken(header.substring(BEARER.length()).trim());
            if (claims.getExpiration() == null) {
                throw new JwtException("Missing expiration");
            }
            email = claims.getSubject();
        } catch (JwtException | IllegalArgumentException e) {
            throw new BusinessException(CommonErrorCode.UNAUTHORIZED);
        }
        UserEntity admin = members.findByEmailAndDeletedFalse(email)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.UNAUTHORIZED));
        if (admin.getRole() != UserRole.ADMIN) {
            throw new BusinessException(CommonErrorCode.FORBIDDEN);
        }
        request.setAttribute(ADMIN_ID, admin.getId());
        return true;
    }
}
