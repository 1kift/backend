package io.github.kift.server.chat.exception;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class ChatErrorResponse {
    private String code;
    private String message;
}
