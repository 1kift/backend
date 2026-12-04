package io.github.kift.server.chat.message.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.github.kift.domain.user.entity.UserRole;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
public class ChatMessageResponse {

    private final String chatId;
    private final String nickname;
    private final String content;
    private final LocalDateTime createdAt;
    private final UserRole role;
    private final MessageType messageType;

    @JsonCreator
    public ChatMessageResponse(
            @JsonProperty("chatId") String chatId,
            @JsonProperty("nickname") String nickname,
            @JsonProperty("content") String content,
            @JsonProperty("createdAt") LocalDateTime createdAt,
            @JsonProperty("role") UserRole role,
            @JsonProperty("messageType") MessageType messageType) {
        this.chatId = chatId;
        this.nickname = nickname;
        this.content = content;
        this.createdAt = createdAt;
        this.role = role == null ? UserRole.USER : role;
        this.messageType = messageType == null ? MessageType.CHAT : messageType;
    }
}
