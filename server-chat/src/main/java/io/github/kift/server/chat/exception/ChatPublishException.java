package io.github.kift.server.chat.exception;

public class ChatPublishException extends RuntimeException {

    public ChatPublishException(String message) {
        super(message);
    }

    public ChatPublishException(String message, Throwable cause) {
        super(message, cause);
    }
}
