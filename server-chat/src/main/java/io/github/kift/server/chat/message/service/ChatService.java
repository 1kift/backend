package io.github.kift.server.chat.message.service;

import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.repository.UserRepository;
import io.github.kift.server.chat.exception.ChatRateLimitedException;
import io.github.kift.server.chat.exception.ChatUnauthorizedException;
import io.github.kift.server.chat.message.dto.ChatMessage;
import io.github.kift.server.chat.message.dto.ChatMessageRequest;
import io.github.kift.server.chat.message.dto.MessageType;
import io.github.kift.server.chat.message.redis.ChatRateLimiter;
import io.github.kift.server.chat.message.repository.ChatHistoryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ChatService {
    private final ChatHistoryRepository chatHistoryRepository;
    private final UserRepository userRepository;
    private final ChatRateLimiter rateLimiter;

    public void sendMessage(Long userId, ChatMessageRequest request) {
        UserEntity user = userRepository.findByIdAndDeletedFalse(userId)
                .orElseThrow(ChatUnauthorizedException::new);
        String chatId = UUID.randomUUID().toString();
        if (rateLimiter.check(userId, chatId) == ChatRateLimiter.Decision.BLOCKED) {
            throw new ChatRateLimitedException();
        }

        ChatMessage message = new ChatMessage(
                chatId,
                userId,
                user.getNickname(),
                user.getRole(),
                MessageType.CHAT,
                request.getContent(),
                LocalDateTime.now(ZoneId.of("Asia/Seoul"))
        );

        chatHistoryRepository.saveAndPublish(message);

    }
}
