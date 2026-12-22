package io.github.kift.server.api.auth.dto;

/** 중복 검사 결과. available 이 true 면 사용할 수 있는 값이다. */
public record AvailabilityResponse(boolean available) {
}
