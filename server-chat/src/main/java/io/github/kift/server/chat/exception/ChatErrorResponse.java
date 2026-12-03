package io.github.kift.server.chat.exception;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class ChatErrorResponse {
    private final String code;
    private final String message;
}
