package io.github.kift.domain.user.repository;

import io.github.kift.domain.user.entity.UserEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;

public interface UserRepository extends JpaRepository<UserEntity, Long> {

    // 탈퇴 회원도 조회된다. 로그인/토큰 검증에는 findByEmailAndDeletedFalse 를 쓴다.
    Optional<UserEntity> findByEmail(String email);

    Optional<UserEntity> findByEmailAndDeletedFalse(String email);

    Optional<UserEntity> findByIdAndDeletedFalse(Long id);

    // 중복 검사는 탈퇴 회원도 포함한다: unique 제약이라 탈퇴 회원의 값도 재사용할 수 없다.

    boolean existsByEmail(String email);

    boolean existsByNickname(String nickname);

    boolean existsByPhone(String phone);
}
