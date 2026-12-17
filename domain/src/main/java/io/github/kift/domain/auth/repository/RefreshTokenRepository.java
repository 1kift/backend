package io.github.kift.domain.auth.repository;

import io.github.kift.domain.auth.entity.RefreshTokenEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;

public interface RefreshTokenRepository extends JpaRepository<RefreshTokenEntity, Long> {

    @Modifying
    @Query("""
            delete from RefreshTokenEntity t
            where t.tokenHash = :hash and t.userId = :userId and t.expiresAt > :now
            """)
    int deleteActive(@Param("hash") String hash, @Param("userId") Long userId, @Param("now") Instant now);

    @Modifying
    @Query("delete from RefreshTokenEntity t where t.tokenHash = :hash")
    int deleteByHash(@Param("hash") String hash);

    @Modifying
    @Query("delete from RefreshTokenEntity t where t.expiresAt <= :now")
    int deleteExpired(@Param("now") Instant now);
}
