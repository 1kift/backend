package io.github.kift.server.api.user.dto;

import jakarta.validation.constraints.NotBlank;

import static io.github.kift.server.api.auth.dto.UserFieldRules.PASSWORD_REQUIRED;

/**
 * 회원 탈퇴. 본인 확인용 비밀번호라 형식은 검사하지 않는다 (PasswordVerifyRequest 와 같음).
 */
public record UserWithdrawRequest(

        @NotBlank(message = PASSWORD_REQUIRED)
        String currentPassword
) {
}
