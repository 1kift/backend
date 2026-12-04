package io.github.kift.server.chat.message.service;

import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.entity.UserRole;
import io.github.kift.server.chat.exception.ChatRateLimitedException;
import io.github.kift.server.chat.exception.ChatUnauthorizedException;
import io.github.kift.server.chat.message.dto.ChatMessage;
import io.github.kift.server.chat.message.dto.ChatMessageRequest;
import io.github.kift.server.chat.message.redis.ChatRateLimiter;
import io.github.kift.server.chat.message.repository.ChatHistoryRepository;
import io.github.kift.server.chat.moderation.ChatSanctionService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ChatService {
    private final ChatHistoryRepository chatHistoryRepository;
    private final ChatSanctionService sanctions;
    private final ChatRateLimiter rateLimiter;
    private final Clock clock;

    @Transactional(noRollbackFor = ChatRateLimitedException.class)
    public void sendMessage(Long userId, ChatMessageRequest request) {
        UserEntity user = sanctions.lockMember(userId);
        if (user == null || user.isDeleted()) {
            throw new ChatUnauthorizedException();
        }
        LocalDateTime now = LocalDateTime.now(clock);
        ChatMessage message = new ChatMessage(
                UUID.randomUUID().toString(),
                userId,
                user.getNickname(),
                user.getRole(),
                request.getContent(),
                now
        );
        if (user.getRole() != UserRole.ADMIN) {
            sanctions.requireCanSend(userId, now);
            if (rateLimiter.check(userId, message.chatId()) == ChatRateLimiter.Decision.BLOCKED) {
                // The transaction commits the evidence and sanction before the private error is emitted.
                throw ChatRateLimitedException.issued(sanctions.recordSpam(message));
            }
        }

        chatHistoryRepository.saveAndPublish(message);
    }
}
