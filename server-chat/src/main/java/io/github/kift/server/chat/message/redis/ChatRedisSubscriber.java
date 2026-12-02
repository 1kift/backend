package io.github.kift.server.chat.message.redis;

import io.github.kift.server.chat.message.dto.ChatMessageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;

@Component
@RequiredArgsConstructor
public class ChatRedisSubscriber implements MessageListener {

    private final JsonMapper jsonMapper;
    private final SimpMessagingTemplate messagingTemplate;

    @Override
    public void onMessage(Message message, byte[] pattern){

        String body = new String(message.getBody(), StandardCharsets.UTF_8);

        ChatMessageResponse response = jsonMapper.readValue(body, ChatMessageResponse.class);

        messagingTemplate.convertAndSend("/topic/chat", response);
    }
}
