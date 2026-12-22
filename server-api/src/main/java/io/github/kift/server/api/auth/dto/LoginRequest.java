package io.github.kift.server.api.auth.dto;

public record LoginRequest(
        String email,
        String password
) {
}
