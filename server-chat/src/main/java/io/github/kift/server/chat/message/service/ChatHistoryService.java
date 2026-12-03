package io.github.kift.server.chat.message.service;

import io.github.kift.server.chat.message.repository.ChatHistoryRepository;
import io.github.kift.server.chat.message.dto.ChatMessageResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

@Service
public class ChatHistoryService {
    private final ChatHistoryRepository chatHistoryRepository;
    private final int fetchSize;
    private final int maxSize;
    private final long maxAgeHours;

    public ChatHistoryService(
            ChatHistoryRepository chatHistoryRepository,
            @Value("${chat.history.fetch-size}") int fetchSize,
            @Value("${chat.history.max-size}") int maxSize,
            @Value("${chat.history.max-age-hours}") long maxAgeHours) {

        if (fetchSize <= 0 || fetchSize > maxSize) {
            throw new IllegalArgumentException(
                    "잘못된 채팅 조회 개수 설정입니다."
            );
        }

        if (maxAgeHours <= 0) {
            throw new IllegalArgumentException(
                    "채팅 조회 유효기간은 1시간 이상이어야 합니다.");
        }

        this.chatHistoryRepository = chatHistoryRepository;
        this.fetchSize = fetchSize;
        this.maxSize = maxSize;
        this.maxAgeHours = maxAgeHours;
    }

    public List<ChatMessageResponse> getRecentMessages() {

        // 1. 채팅 조회 기준 시간 계산
        LocalDateTime cutoff = LocalDateTime
                .now(ZoneId.of("Asia/Seoul"))
                .minusHours(maxAgeHours);

        // 2. 저장된 채팅 중 유효기간 이내 메시지만 조회
        List<ChatMessageResponse> validMessages =
                chatHistoryRepository.findRecent(maxSize)
                        .stream()
                        .filter(message ->
                                !message.getCreatedAt().isBefore(cutoff))
                        .toList();

        // 3. 유효한 메시지 중 최근 fetchSize개 선택
        int startIndex = Math.max(
                0, validMessages.size() - fetchSize);

        return validMessages.subList(
                startIndex, validMessages.size());
    }
}
