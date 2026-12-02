package io.github.kift.server.chat.message.service;

import io.github.kift.server.chat.message.Repository.ChatHistoryRepository;
import io.github.kift.server.chat.message.dto.ChatMessageResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class ChatHistoryService {
    private final ChatHistoryRepository chatHistoryRepository;
    private final int fetchSize;

    public ChatHistoryService(
            ChatHistoryRepository chatHistoryRepository,
            @Value("${chat.history.fetch-size}") int fetchSize,
            @Value("${chat.history.max-size}") int maxSize) {

        if (fetchSize <= 0 || fetchSize > maxSize) {
            throw new IllegalArgumentException(
                    "잘못된 채팅 조회 개수 설정입니다."
            );
        }

        this.chatHistoryRepository = chatHistoryRepository;
        this.fetchSize = fetchSize;
    }

    public List<ChatMessageResponse> getRecentMessages(
            Long eventId) {

        return chatHistoryRepository.findRecent(
                eventId,
                fetchSize
        );
    }
}
