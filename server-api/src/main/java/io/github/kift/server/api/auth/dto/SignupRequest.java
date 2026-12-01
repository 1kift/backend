package io.github.kift.server.api.auth.dto;

public record SignupRequest(
        String email,
        String password,
        String name,
        String nickname,
        String phone
) {
}
