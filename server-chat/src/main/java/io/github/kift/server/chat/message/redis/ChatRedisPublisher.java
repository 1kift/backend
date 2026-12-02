package io.github.kift.server.chat.message.redis;

import io.github.kift.server.chat.exception.ChatPublishException;
import io.github.kift.server.chat.message.dto.ChatMessageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@Component
@RequiredArgsConstructor
public class ChatRedisPublisher {

    private final StringRedisTemplate redisTemplate;
    private final JsonMapper jsonMapper;
    private final ChannelTopic chatChannelTopic;

    public void publish(ChatMessageResponse response) {

        try {
            String message = jsonMapper.writeValueAsString(response);

            Long subscriberCount = redisTemplate.convertAndSend(chatChannelTopic.getTopic(), message);

            if (subscriberCount == null || subscriberCount == 0) {
                throw new ChatPublishException("Redis 메시지 구독자 없음 또는 발행 결과 확인 불가");
            }
        }   catch(JacksonException e) {
            throw new ChatPublishException("채팅 메시지 직렬화 실패", e);
        } catch(DataAccessException e){
            throw new ChatPublishException("Redis 메시지 발행 실패", e);
        }

    }
}
