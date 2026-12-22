package io.github.kift.server.api.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import static io.github.kift.server.api.auth.dto.UserFieldRules.*;

public record SignupRequest(

        @NotBlank(message = EMAIL_REQUIRED)
        @Email(message = EMAIL_MESSAGE)
        @Size(max = EMAIL_MAX, message = EMAIL_MESSAGE)
        String email,

        @NotBlank(message = PASSWORD_REQUIRED)
        @Pattern(regexp = PASSWORD_REGEX, message = PASSWORD_MESSAGE)
        String password,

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
