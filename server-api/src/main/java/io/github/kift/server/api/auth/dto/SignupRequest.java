package io.github.kift.server.api.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import static io.github.kift.server.api.auth.dto.UserFieldRules.*;

public record SignupRequest(

        @NotBlank(message = "이메일은 필수입니다.")
        @Email(message = EMAIL_MESSAGE)
        @Size(max = EMAIL_MAX, message = EMAIL_MESSAGE)
        String email,

        @NotBlank(message = "비밀번호는 필수입니다.")
        @Pattern(regexp = PASSWORD_REGEX, message = PASSWORD_MESSAGE)
        String password,

        @NotBlank(message = "이름은 필수입니다.")
        @Size(max = NAME_MAX, message = NAME_MESSAGE)
        String name,

        @NotBlank(message = "닉네임은 필수입니다.")
        @Size(max = NICKNAME_MAX, message = NICKNAME_MESSAGE)
        String nickname,

        @NotBlank(message = "전화번호는 필수입니다.")
        @Pattern(regexp = PHONE_REGEX, message = PHONE_MESSAGE)
        String phone
) {
}
