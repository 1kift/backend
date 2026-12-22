package io.github.kift.server.chat.exception;

public class ChatRateLimitUnavailableException extends ChatStorageException {

    public ChatRateLimitUnavailableException(Throwable cause) {
        super("채팅 전송 제한을 확인할 수 없습니다.", cause);
    }
}
