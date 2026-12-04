package io.github.kift.server.chat.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties("chat.rate-limit")
public record ChatRateLimitProperties(Duration window, int maxMessages) {

    public ChatRateLimitProperties {
        if (window == null || window.toMillis() < 1) {
            throw new IllegalArgumentException("chat.rate-limit.window는 1ms 이상이어야 합니다.");
        }
        if (maxMessages < 1) {
            throw new IllegalArgumentException("chat.rate-limit.max-messages는 1 이상이어야 합니다.");
        }
    }
}
