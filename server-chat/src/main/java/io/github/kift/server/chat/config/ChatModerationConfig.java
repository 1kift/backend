package io.github.kift.server.chat.config;

import io.github.kift.server.chat.message.repository.ChatHistoryRepository;
import io.github.kift.server.chat.moderation.ChatModerationWorker;
import io.github.kift.server.chat.moderation.ChatSanctionService;
import io.github.kift.server.chat.moderation.MessageClassifier;
import io.github.kift.server.chat.moderation.ai.BatchLlmMessageClassifier;
import io.github.kift.server.chat.moderation.redis.ModerationStream;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

// chat.moderation.enabled=true일 때만 판별기와 워커를 띄운다 (docs/chat/04-connect.md).
@Configuration
@ConditionalOnProperty(name = "chat.moderation.enabled", havingValue = "true")
public class ChatModerationConfig {

    @Bean
    public MessageClassifier messageClassifier(ChatModerationProperties properties) {
        return new BatchLlmMessageClassifier(
                BatchLlmMessageClassifier.claude(properties.baseUrl(), properties.apiKey(), properties.model()));
    }

    @Bean
    public ChatModerationWorker chatModerationWorker(ModerationStream stream, MessageClassifier classifier,
                                                     ChatHistoryRepository history, ChatSanctionService sanctions,
                                                     ChatModerationProperties properties) {
        return new ChatModerationWorker(stream, classifier, history, sanctions::recordDetectedAbuse,
                properties.batchSize(), properties.workers());
    }
}
