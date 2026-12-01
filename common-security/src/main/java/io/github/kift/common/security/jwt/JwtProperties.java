package io.github.kift.common.security.jwt;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "kift.jwt")
public record JwtProperties(long accessExpMin, long refreshExpMin, String secretKey) {
}
