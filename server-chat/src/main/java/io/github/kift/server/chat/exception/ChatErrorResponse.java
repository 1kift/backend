package io.github.kift.server.chat.exception;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.kift.domain.chat.entity.SanctionType;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ChatErrorResponse {
    private final String code;
    private final String message;
    private final SanctionType sanctionType;
    private final LocalDateTime expiresAt;

    public ChatErrorResponse(String code, String message) {
        this(code, message, null, null);
    }
}
