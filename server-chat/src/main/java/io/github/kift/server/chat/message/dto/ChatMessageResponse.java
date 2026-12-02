package io.github.kift.server.chat.message.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
public class ChatMessageResponse {

    private final String chatId;
    private Long eventId;
    private final String nickname;
    private final String content;
    private final LocalDateTime createdAt;

    @JsonCreator
    public ChatMessageResponse(
            @JsonProperty("chatId") String chatId,
            @JsonProperty("eventId") Long eventId,
            @JsonProperty("nickname") String nickname,
            @JsonProperty("content") String content,
            @JsonProperty("createdAt") LocalDateTime createdAt) {
        this.chatId = chatId;
        this.eventId = eventId;
        this.nickname = nickname;
        this.content = content;
        this.createdAt = createdAt;
    }
}
