package io.github.kift.server.chat.message.redis;

import io.github.kift.server.chat.message.dto.ChatMessageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@RequiredArgsConstructor
public class ChatRedisPublisher {
    private final StringRedisTemplate redisTemplate;
    private final JsonMapper jsonMapper;
    private final ChannelTopic chatChannelTopic;

    public void publish(ChatMessageResponse response) {

        String message = jsonMapper.writeValueAsString(response);

        redisTemplate.convertAndSend(chatChannelTopic.getTopic(),message);
    }
}
