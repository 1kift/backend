package io.github.kift.server.chat.message.redis;

import io.github.kift.server.chat.message.dto.ChatMessageResponse;
import io.github.kift.server.chat.message.dto.ChatVisibilityEvent;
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

        String body = new String(message.getBody(), StandardCharsets.UTF_8); // 찐 내용

        try {
            var payload = jsonMapper.readTree(body);
            String eventType = payload.path("eventType").asText();
            if (ChatVisibilityEvent.CHAT_HIDDEN.equals(eventType) || ChatVisibilityEvent.CHAT_MASKED.equals(eventType)) {
                var event = jsonMapper.treeToValue(payload, ChatVisibilityEvent.class);
                if (event.chatId() != null) {
                    messagingTemplate.convertAndSend(ChatVisibilityEvent.DESTINATION, event);
                }
                return;
            }
            ChatMessageResponse response = jsonMapper.treeToValue(payload, ChatMessageResponse.class);

            if (response == null
                    || response.getChatId() == null
                    || response.getNickname() == null
                    || response.getContent() == null
                    || response.getCreatedAt() == null) {

                log.warn("Redis 채팅 메시지 필수 데이터 누락");
                return;
            }
            messagingTemplate.convertAndSend("/topic/chat", response);
        } catch (JacksonException e) {
            log.error(
                    "Redis 채팅 메시지 역직렬화 실패: {}",
                    e.getClass().getSimpleName()
            );
        }

    }
}

