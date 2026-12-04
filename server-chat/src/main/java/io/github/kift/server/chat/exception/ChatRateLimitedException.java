package io.github.kift.server.chat.exception;

public class ChatRateLimitedException extends RuntimeException {

    public ChatRateLimitedException() {
        super("채팅을 너무 빠르게 보내고 있습니다. 잠시 후 다시 시도해 주세요.");
    }
}
