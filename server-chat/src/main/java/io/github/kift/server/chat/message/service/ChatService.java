package io.github.kift.server.chat.message.service;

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

    public void sendMessage(ChatMessageRequest request) {
        ChatMessageResponse response = new ChatMessageResponse(
                UUID.randomUUID().toString(),
                request.getNickname(),
                request.getContent(),
                LocalDateTime.now()
        );

        redisPublisher.publish(response);
    }
}
