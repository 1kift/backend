package io.github.kift.server.api.auth.service;

import io.github.kift.common.jwt.JWTUtil;
import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.repository.UserRepository;
import io.github.kift.server.api.auth.dto.LoginResponse;
import io.github.kift.server.api.auth.dto.ReissueResponse;
import io.github.kift.server.api.auth.exception.AuthErrorCode;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Service
@RequiredArgsConstructor
public class AuthTokenService {

    private final JWTUtil jwtUtil;
    private final UserRepository userRepository;
    private final RefreshTokenStore refreshTokenStore;

    @Transactional
    public LoginResponse issueOnLogin(UserEntity user) {
        String refreshToken = jwtUtil.createRefreshToken(user.getEmail());
        Instant expiresAt = jwtUtil.parseRefreshToken(refreshToken).getExpiration().toInstant();
        refreshTokenStore.save(user.getId(), refreshToken, expiresAt);
        return new LoginResponse(createAccessToken(user), refreshToken);
    }

    // 같은 해시의 DELETE가 새 해시의 INSERT 구간까지 잠그지 않도록 한다.
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ReissueResponse reissue(String refreshToken) {
        Claims claims;
        try {
            claims = jwtUtil.parseRefreshToken(refreshToken);
        } catch (JwtException | IllegalArgumentException e) {
            throw new BusinessException(AuthErrorCode.INVALID_REFRESH_TOKEN);
        }

        // 탈퇴 여부와 현재 권한은 재발급 시점에 다시 확인한다.
        UserEntity user = userRepository.findByEmailAndDeletedFalse(claims.getSubject())
                .orElseThrow(() -> new BusinessException(AuthErrorCode.INVALID_REFRESH_TOKEN));
        if (!refreshTokenStore.consume(user.getId(), refreshToken)) {
            throw new BusinessException(AuthErrorCode.INVALID_REFRESH_TOKEN);
        }

        Instant expiresAt = claims.getExpiration().toInstant();
        String nextRefresh = jwtUtil.createRefreshToken(user.getEmail(), expiresAt);
        refreshTokenStore.save(user.getId(), nextRefresh, expiresAt);
        return new ReissueResponse(createAccessToken(user), nextRefresh);
    }

    public void logout(String refreshToken) {
        // 제출한 값의 해시로만 삭제한다. 이미 회수됐거나 만료된 토큰도 같은 응답을 받는다.
        refreshTokenStore.revoke(refreshToken);
    }

    private String createAccessToken(UserEntity user) {
        return jwtUtil.createAccessToken(user.getEmail(), user.getName(), user.getNickname(), user.getRole().name());
    }
}
