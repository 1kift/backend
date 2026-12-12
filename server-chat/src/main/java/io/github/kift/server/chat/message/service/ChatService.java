package io.github.kift.server.chat.message.service;

import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.entity.UserRole;
import io.github.kift.server.chat.message.dto.ChatMessage;
import io.github.kift.server.chat.message.dto.ChatMessageRequest;
import io.github.kift.server.chat.message.redis.ChatRateLimiter;
import io.github.kift.server.chat.message.repository.ChatHistoryRepository;
import io.github.kift.server.chat.moderation.ChatSanctionService;
import io.github.kift.server.chat.moderation.redis.ModerationStream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ChatService {
    private final ChatHistoryRepository chatHistoryRepository;
    private final ChatSanctionService sanctions;
    private final ChatRateLimiter rateLimiter;
    private final ModerationStream moderationStream;
    private final Clock clock;

    public void sendMessage(Long userId, ChatMessageRequest request) {
        UserEntity user = sanctions.requireEligibleSender(userId);
        LocalDateTime now = LocalDateTime.now(clock);
        ChatMessage message = new ChatMessage(
                UUID.randomUUID().toString(),
                userId,
                user.getNickname(),
                user.getRole(),
                request.getContent(),
                now
        );
        if (user.getRole() != UserRole.ADMIN
                && rateLimiter.check(userId, message.chatId()) == ChatRateLimiter.Decision.BLOCKED) {
            message = sanctions.handleSpam(message);
        }

        chatHistoryRepository.saveAndPublish(message);
        if (user.getRole() != UserRole.ADMIN) {
            moderationStream.add(message);   // 판별은 워커가 따로 한다 (docs/chat/04-connect.md ③)
        }
    }
}
