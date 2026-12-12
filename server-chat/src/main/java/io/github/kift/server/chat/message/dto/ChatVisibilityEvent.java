package io.github.kift.server.chat.message.dto;

public record ChatVisibilityEvent(String eventType, String chatId) {

    public static final String CHAT_HIDDEN = "CHAT_HIDDEN";
    // 판별기가 문제라고 본 채팅. 화면에서 내용을 *****로 바꾼다 (docs/chat/04-connect.md).
    public static final String CHAT_MASKED = "CHAT_MASKED";
    public static final String DESTINATION = "/topic/chat/events";

    public static ChatVisibilityEvent hidden(String chatId) {
        return new ChatVisibilityEvent(CHAT_HIDDEN, chatId);
    }

    public static ChatVisibilityEvent masked(String chatId) {
        return new ChatVisibilityEvent(CHAT_MASKED, chatId);
    }
}
