package io.github.kift.server.chat.exception;

import io.github.kift.domain.chat.entity.ChatSanctionEntity;
import io.github.kift.domain.chat.entity.SanctionType;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
public class ChatRateLimitedException extends RuntimeException {

    private final String code;
    private final SanctionType sanctionType;
    private final LocalDateTime expiresAt;

    private ChatRateLimitedException(String code, ChatSanctionEntity sanction) {
        super(sanction.getSanctionType() == SanctionType.BAN
                ? "채팅이 정지되었습니다. 관리자만 해제할 수 있습니다."
                : "채팅 전송이 일시적으로 제한되었습니다.");
        this.code = code;
        this.sanctionType = sanction.getSanctionType();
        this.expiresAt = sanction.getExpiresAt();
    }

    public static ChatRateLimitedException issued(ChatSanctionEntity sanction) {
        return new ChatRateLimitedException("CHAT_RATE_LIMITED", sanction);
    }

    public static ChatRateLimitedException active(ChatSanctionEntity sanction) {
        return new ChatRateLimitedException("CHAT_SANCTIONED", sanction);
    }
}
