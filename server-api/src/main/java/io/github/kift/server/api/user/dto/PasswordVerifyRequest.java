package io.github.kift.server.api.user.dto;

import jakarta.validation.constraints.NotBlank;

import static io.github.kift.server.api.auth.dto.UserFieldRules.PASSWORD_REQUIRED;

/**
 * 본인 확인용 비밀번호. 저장된 비밀번호와 비교만 하므로 형식(PASSWORD_REGEX)은 검사하지 않는다.
 * 형식이 틀린 값은 불일치(INVALID_PASSWORD)로 응답된다.
 */
public record PasswordVerifyRequest(

        @NotBlank(message = PASSWORD_REQUIRED)
        String password
) {
}
