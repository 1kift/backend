package io.github.kift.server.api.auth.dto;

/** 보호 API에는 accessToken만 사용한다. refreshToken은 재발급용이다. */
public record LoginResponse(String accessToken, String refreshToken) {
}
