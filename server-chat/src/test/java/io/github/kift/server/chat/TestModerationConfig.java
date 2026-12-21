package io.github.kift.server.chat;

import io.github.kift.domain.chat.entity.SanctionReason;
import io.github.kift.server.chat.moderation.MessageClassifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;

import java.util.Optional;

@TestConfiguration
class TestModerationConfig {

    static void enable(DynamicPropertyRegistry registry) {
        ChatJpaIntegrationTest.isolatedServices(registry);
        registry.add("chat.moderation.enabled", () -> true);
        registry.add("chat.moderation.base-url", () -> "http://127.0.0.1:1");
        registry.add("chat.moderation.api-key", () -> "fixture");
        registry.add("chat.moderation.workers", () -> 1);
    }

    @Bean @Primary
    MessageClassifier fixtureClassifier() {
        return content -> switch (content) {
            case "판별용 비하 표현", "씨발!", "쓰바로마 제제이야" -> Optional.of(SanctionReason.ABUSE);
            case "판별용 광고" -> Optional.of(SanctionReason.ADVERTISEMENT);
            case "판별용 개인정보" -> Optional.of(SanctionReason.PRIVACY);
            default -> Optional.empty();
        };
    }
}
