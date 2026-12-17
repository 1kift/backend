package io.github.kift.server.api.auth.service;

import io.github.kift.domain.auth.entity.RefreshTokenEntity;
import io.github.kift.domain.auth.repository.RefreshTokenRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
public class RefreshTokenStore {

    private final RefreshTokenRepository repository;

    public void save(Long userId, String refreshToken, Instant expiresAt) {
        repository.save(RefreshTokenEntity.create(userId, hash(refreshToken), expiresAt));
    }

    /** 재발급 트랜잭션에서 유효한 기존 토큰을 직접 삭제한 요청만 교체를 계속한다. */
    public boolean consume(Long userId, String refreshToken) {
        return repository.deleteActive(hash(refreshToken), userId, Instant.now()) == 1;
    }

    @Transactional
    public boolean revoke(String refreshToken) {
        return repository.deleteByHash(hash(refreshToken)) == 1;
    }

    // 만료 여부는 재발급할 때 확인한다. 정리 주기가 지나기 전에도 만료된 행은 쓸 수 없다.
    @Scheduled(initialDelay = 1, fixedDelay = 1, timeUnit = TimeUnit.HOURS)
    @Transactional
    public void deleteExpired() {
        repository.deleteExpired(Instant.now());
    }

    private static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", e);
        }
    }
}
