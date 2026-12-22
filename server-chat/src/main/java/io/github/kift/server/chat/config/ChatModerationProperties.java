package io.github.kift.server.chat.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("chat.moderation")
public record ChatModerationProperties(boolean enabled, String baseUrl, String apiKey, String model,
                                       int batchSize, int workers) {

    public ChatModerationProperties {
        if (enabled && (baseUrl == null || baseUrl.isBlank() || apiKey == null || apiKey.isBlank())) {
            throw new IllegalArgumentException("chat.moderation을 켜려면 GMS_BASE_URL과 GMS_KEY가 필요합니다.");
        }
        if (batchSize < 1 || workers < 1) {
            throw new IllegalArgumentException("chat.moderation.batch-size와 workers는 1 이상이어야 합니다.");
        }
    }
}
