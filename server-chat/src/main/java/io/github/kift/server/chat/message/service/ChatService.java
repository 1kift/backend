package io.github.kift.server.chat.message.service;

import io.github.kift.server.chat.message.Repository.ChatHistoryRepository;
import io.github.kift.server.chat.message.dto.ChatMessageRequest;
import io.github.kift.server.chat.message.dto.ChatMessageResponse;
import io.github.kift.server.chat.message.redis.ChatRedisPublisher;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ChatService {
    private final ChatRedisPublisher redisPublisher;
    private final ChatHistoryRepository chatHistoryRepository;

    public void sendMessage(Long eventId, ChatMessageRequest request) {
        ChatMessageResponse response = new ChatMessageResponse(
                UUID.randomUUID().toString(),
                eventId,
                request.getNickname(),
                request.getContent(),
                LocalDateTime.now()
        );

        // Redis List에 채팅 내역 저장
        chatHistoryRepository.save(response);

        // Redis Pub/Sub를 통한 실시간 전파
        redisPublisher.publish(response);
    }
}
