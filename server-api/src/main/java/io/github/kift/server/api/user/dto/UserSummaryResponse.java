package io.github.kift.server.api.user.dto;

import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.entity.UserRole;

import java.time.LocalDateTime;

/**
 * 관리자 회원 목록 응답. 탈퇴 여부와 탈퇴 일시를 포함한다.
 * 내부 PK(id)와 비밀번호는 노출하지 않는다. 회원을 구분하는 값은 email(unique)이다.
 */
public record UserSummaryResponse(
        String email,
        String name,
        String nickname,
        String phone,
        UserRole role,
        boolean deleted,
        LocalDateTime createdAt,
        LocalDateTime deletedAt
) {

    public static UserSummaryResponse from(UserEntity user) {
        return new UserSummaryResponse(
                user.getEmail(),
                user.getName(),
                user.getNickname(),
                user.getPhone(),
                user.getRole(),
                user.isDeleted(),
                user.getCreatedAt(),
                user.getDeletedAt()
        );
    }
}
