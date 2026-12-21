package io.github.kift.server.chat.message.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.github.kift.domain.user.entity.UserRole;

import java.time.LocalDateTime;

@JsonIgnoreProperties("messageType")
public record ChatMessage(String chatId, Long userId, String nickname, UserRole role,
                          String content, LocalDateTime createdAt) {

    // 화면과 최근 기록에 표시할 내용. 욕설의 원문은 제재 증거로 별도 보관한다.
    public static final String MASKED_CONTENT = "****";

    public ChatMessageResponse toResponse() {
        return new ChatMessageResponse(chatId, nickname, content, createdAt, role);
    }

    public ChatMessageResponse toMaskedResponse() {
        return new ChatMessageResponse(chatId, nickname, MASKED_CONTENT, createdAt, role);
    }
}
