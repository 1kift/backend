package io.github.kift.domain.user.repository;

import io.github.kift.domain.user.entity.UserEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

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

    /**
     * 관리자 회원 목록 검색.
     * name 이 null 이면 전체, 아니면 이름에 name 이 포함된 회원.
     * withdrawn 이 null 이면 전체, true 면 탈퇴 회원만, false 면 활성 회원만.
     */
    @Query("""
            SELECT u FROM UserEntity u
             WHERE (:withdrawn IS NULL OR u.deleted = :withdrawn)
               AND (:name IS NULL OR u.name LIKE concat('%', :name, '%'))
            """)
    Page<UserEntity> search(@Param("name") String name,
                            @Param("withdrawn") Boolean withdrawn,
                            Pageable pageable);
}
