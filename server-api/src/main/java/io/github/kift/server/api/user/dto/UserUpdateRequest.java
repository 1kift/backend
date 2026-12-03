package io.github.kift.server.api.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import static io.github.kift.server.api.auth.dto.UserFieldRules.*;

/**
 * 내 정보 수정. email 은 변경할 수 없어서 받지 않는다.
 * 바꾸지 않는 필드도 현재 값을 그대로 보낸다 (전체 수정).
 * currentPassword 는 본인 확인용이라 형식은 검사하지 않는다 (PasswordVerifyRequest 와 같음).
 */
public record UserUpdateRequest(

        @NotBlank(message = PASSWORD_REQUIRED)
        String currentPassword,

        @NotBlank(message = NAME_REQUIRED)
        @Size(max = NAME_MAX, message = NAME_MESSAGE)
        String name,

        @NotBlank(message = NICKNAME_REQUIRED)
        @Size(max = NICKNAME_MAX, message = NICKNAME_MESSAGE)
        String nickname,

        @NotBlank(message = PHONE_REQUIRED)
        @Pattern(regexp = PHONE_REGEX, message = PHONE_MESSAGE)
        String phone
) {
}
