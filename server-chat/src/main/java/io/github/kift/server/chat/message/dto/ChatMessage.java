package io.github.kift.server.chat.message.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.github.kift.domain.user.entity.UserRole;

import java.time.LocalDateTime;

@JsonIgnoreProperties("messageType")
public record ChatMessage(String chatId, Long userId, String nickname, UserRole role,
                          String content, LocalDateTime createdAt) {

    // 판별기가 가린 채팅은 이 내용으로 보여 준다. 원문은 기록에 그대로 두어 관리자가 제재 증거로 쓴다.
    public static final String MASKED_CONTENT = "*****";

    public ChatMessageResponse toResponse() {
        return new ChatMessageResponse(chatId, nickname, content, createdAt, role);
    }

    public ChatMessageResponse toMaskedResponse() {
        return new ChatMessageResponse(chatId, nickname, MASKED_CONTENT, createdAt, role);
    }
}
