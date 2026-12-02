package io.github.kift.server.chat.message.redis;

import io.github.kift.server.chat.message.dto.ChatMessageResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;

@Slf4j
@Component
@RequiredArgsConstructor
public class ChatRedisSubscriber implements MessageListener {

    private final JsonMapper jsonMapper;
    private final SimpMessagingTemplate messagingTemplate;

    @Override
    public void onMessage(Message message, byte[] pattern) {

        String body = new String(message.getBody(), StandardCharsets.UTF_8);

        try {
            ChatMessageResponse response = jsonMapper.readValue(body, ChatMessageResponse.class);

            if (response == null
                    || response.getChatId() == null
                    || response.getEventId() == null
                    || response.getEventId() <= 0
                    || response.getNickname() == null
                    || response.getContent() == null
                    || response.getCreatedAt() == null) {

                log.warn("Redis 채팅 메시지 필수 데이터 누락");
                return;
            }
            messagingTemplate.convertAndSend("/topic/chat/" + response.getEventId(), response);
        } catch (JacksonException e) {
            log.error(
                    "Redis 채팅 메시지 역직렬화 실패: {}",
                    e.getClass().getSimpleName()
            );
        }

    }
}

