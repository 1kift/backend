package io.github.kift.server.chat.message.dto;

import io.github.kift.domain.user.entity.UserRole;

import java.time.LocalDateTime;

public record ChatMessage(String chatId, Long userId, String nickname, UserRole role, MessageType messageType,
                          String content, LocalDateTime createdAt) {

    public ChatMessageResponse toResponse() {
        return new ChatMessageResponse(chatId, nickname, content, createdAt, role, messageType);
    }
}
