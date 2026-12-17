package io.github.kift.server.api.auth.dto;

public record ReissueResponse(String accessToken, String refreshToken) {
}
