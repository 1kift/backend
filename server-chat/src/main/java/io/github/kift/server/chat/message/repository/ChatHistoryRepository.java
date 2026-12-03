package io.github.kift.server.chat.message.repository;

import io.github.kift.server.chat.exception.ChatStorageException;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.listener.ChannelTopic;
import tools.jackson.core.JacksonException;
import io.github.kift.server.chat.message.dto.ChatMessageResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;
import io.github.kift.server.chat.exception.ChatPublishException;

import java.util.List;

@Repository
public class ChatHistoryRepository {

    private static final String HISTORY_KEY = "chat:history:global";



    private final StringRedisTemplate redisTemplate;
    private final JsonMapper jsonMapper;
    private final int maxSize;
    private final ChannelTopic chatChannelTopic;

    public ChatHistoryRepository(
            StringRedisTemplate redisTemplate,
            JsonMapper jsonMapper,
            @Value("${chat.history.max-size}") int maxSize,
            ChannelTopic chatChannelTopic) {

        if (maxSize <= 0) {
            throw new IllegalArgumentException(
                    "채팅 최대 보관 개수는 1 이상이어야 합니다."
            );
        }

        this.redisTemplate = redisTemplate;
        this.jsonMapper = jsonMapper;
        this.maxSize = maxSize;
        this.chatChannelTopic = chatChannelTopic;
    }

    private static final DefaultRedisScript<Long> SAVE_AND_PUBLISH_SCRIPT =
            new DefaultRedisScript<>("""
                    redis.call('RPUSH', KEYS[1], ARGV[1])
                    redis.call('LTRIM', KEYS[1], -tonumber(ARGV[2]), -1)
                    
                    local result = redis.pcall('PUBLISH', ARGV[3], ARGV[1])
                    
                    if type(result) == 'table' and result.err then
                        return -1
                    end
                    
                    return result
                    """, Long.class);

    public void saveAndPublish(ChatMessageResponse response) {

        Long subscriberCount;

        try {
            String message = jsonMapper.writeValueAsString(response);

            subscriberCount = redisTemplate.execute(
                    SAVE_AND_PUBLISH_SCRIPT,
                    List.of(HISTORY_KEY),
                    message,
                    String.valueOf(maxSize),
                    chatChannelTopic.getTopic()
            );

        } catch (JacksonException | DataAccessException e) {
            throw new ChatStorageException(
                    "채팅 메시지 저장 결과를 확인할 수 없습니다.", e
            );
        }

        if (subscriberCount == null) {
            throw new ChatStorageException(
                    "채팅 처리 결과를 확인할 수 없습니다.", null
            );
        }

        if (subscriberCount < 0) {
            throw new ChatPublishException(
                    "Redis 메시지 발행 실패"
            );
        }

        if (subscriberCount == 0) {
            throw new ChatPublishException(
                    "Redis 메시지 구독자 없음"
            );
        }
    }

    public List<ChatMessageResponse> findRecent(int fetchSize) {

        List<String> messages = redisTemplate.opsForList()
                .range(HISTORY_KEY, -fetchSize, -1);

        return messages.stream()
                .map(message -> jsonMapper.readValue(
                        message, ChatMessageResponse.class))
                .toList();
    }


}
