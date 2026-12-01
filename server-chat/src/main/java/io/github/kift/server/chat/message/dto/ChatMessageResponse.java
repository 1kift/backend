package io.github.kift.server.chat.message.dto;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
@AllArgsConstructor
public class ChatMessageResponse {

    private String chatId;
    private String nickname;
    private String content;
    private LocalDateTime createdAt;
}
