package io.github.kift.server.chat.message.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.github.kift.domain.user.entity.UserRole;

import java.time.LocalDateTime;

@JsonIgnoreProperties("messageType")
public record ChatMessage(String chatId, Long userId, String nickname, UserRole role,
                          String content, LocalDateTime createdAt) {

    public ChatMessageResponse toResponse() {
        return new ChatMessageResponse(chatId, nickname, content, createdAt, role);
    }
}
