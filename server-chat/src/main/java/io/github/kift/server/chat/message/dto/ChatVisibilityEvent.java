package io.github.kift.server.chat.message.dto;

public record ChatVisibilityEvent(String eventType, String chatId) {

    public static final String CHAT_HIDDEN = "CHAT_HIDDEN";
    public static final String DESTINATION = "/topic/chat/events";

    public static ChatVisibilityEvent hidden(String chatId) {
        return new ChatVisibilityEvent(CHAT_HIDDEN, chatId);
    }
}
