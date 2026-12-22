package io.github.kift.server.api.user.dto;

import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.entity.UserRole;

import java.time.LocalDateTime;

/**
 * 내 회원 정보 조회 응답. 내부 PK(id)와 비밀번호는 노출하지 않는다.
 */
public record MyInfoResponse(
        String email,
        String name,
        String nickname,
        String phone,
        UserRole role,
        LocalDateTime createdAt
) {

    public static MyInfoResponse from(UserEntity user) {
        return new MyInfoResponse(
                user.getEmail(),
                user.getName(),
                user.getNickname(),
                user.getPhone(),
                user.getRole(),
                user.getCreatedAt()
        );
    }
}
