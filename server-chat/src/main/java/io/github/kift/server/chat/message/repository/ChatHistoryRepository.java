package io.github.kift.server.chat.message.repository;

import io.github.kift.server.chat.exception.ChatStorageException;
import org.springframework.dao.DataAccessException;
import tools.jackson.core.JacksonException;
import io.github.kift.server.chat.message.dto.ChatMessageResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

@Repository
public class ChatHistoryRepository {

    private static final String HISTORY_KEY = "chat:history:global";

    private static final DefaultRedisScript<Long> SAVE_SCRIPT =
            new DefaultRedisScript<>("""
                    redis.call('RPUSH', KEYS[1], ARGV[1])
                    redis.call('LTRIM',KEYS[1], -tonumber(ARGV[2]), -1)
                    return redis.call('LLEN', KEYS[1])
                    """, Long.class);

    private final StringRedisTemplate redisTemplate;
    private final JsonMapper jsonMapper;
    private final int maxSize;

    public ChatHistoryRepository(
            StringRedisTemplate redisTemplate,
            JsonMapper jsonMapper,
            @Value("${chat.history.max-size}") int maxSize) {

        if (maxSize <=0) {
            throw new IllegalArgumentException(
                    "채팅 최대 보관 개수는 1 이상이어야 합니다."
            );
        }

        this.redisTemplate = redisTemplate;
        this.jsonMapper = jsonMapper;
        this.maxSize = maxSize;
    }

    public void save(ChatMessageResponse response) {

        try {
            String message = jsonMapper.writeValueAsString(response);

            redisTemplate.execute(
                    SAVE_SCRIPT,
                    List.of(HISTORY_KEY),
                    message,
                    String.valueOf(maxSize)
            );

        } catch (JacksonException e) {
            throw new ChatStorageException(
                    "채팅 메시지 저장용 직렬화 실패", e);

        } catch (DataAccessException e) {
            throw new ChatStorageException(
                    "Redis 채팅 메시지 저장 실패", e);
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
