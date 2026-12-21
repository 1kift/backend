package io.github.kift.server.chat.message.repository;

import io.github.kift.server.chat.message.dto.ChatMessage;
import io.github.kift.server.chat.message.dto.ChatMessageResponse;
import io.github.kift.server.chat.message.dto.ChatVisibilityEvent;
import io.github.kift.server.chat.exception.ChatPublishException;
import io.github.kift.server.chat.exception.ChatStorageException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.stereotype.Repository;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.stream.Stream;

@Repository
public class ChatHistoryRepository {

    private static final String HISTORY_KEY = "chat:history:global";
    private static final String HIDDEN_KEY_PREFIX = "chat:hidden:";
    private static final String MASKED_KEY_PREFIX = "chat:masked:";
    private static final Duration HIDDEN_TTL = Duration.ofHours(24);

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
                    local result = redis.pcall('PUBLISH', ARGV[3], ARGV[4])
                    if result == 0 or (type(result) == 'table' and result.err) then
                        redis.call('RPOP', KEYS[1])
                        return result == 0 and 0 or -1
                    end
                    redis.call('LTRIM', KEYS[1], -tonumber(ARGV[2]), -1)
                    return result
                    """, Long.class);

    private static final DefaultRedisScript<Long> HIDE_AND_PUBLISH_SCRIPT = new DefaultRedisScript<>("""
            local messages = redis.call('LRANGE', KEYS[1], -tonumber(ARGV[1]), -1)
            for _, json in ipairs(messages) do
                local ok, message = pcall(cjson.decode, json)
                if ok and type(message) == 'table' and message.chatId == ARGV[2] then
                    redis.call('SET', KEYS[2], '1', 'EX', ARGV[5])
                    local result = redis.pcall('PUBLISH', ARGV[3], ARGV[4])
                    if type(result) == 'table' and result.err then return -1 end
                    return result
                end
            end
            return -2
            """, Long.class);

    // 기록에서 찾지 않는다. 판별이 끝났을 때 이미 기록(200개)에서 밀려났어도 화면에서는 가려야 하기 때문이다.
    private static final DefaultRedisScript<Long> MASK_AND_PUBLISH_SCRIPT = new DefaultRedisScript<>("""
            redis.call('SET', KEYS[1], '1', 'EX', ARGV[3])
            local result = redis.pcall('PUBLISH', ARGV[1], ARGV[2])
            if type(result) == 'table' and result.err then return -1 end
            return result
            """, Long.class);

    public void saveAndPublish(ChatMessage message) {

        Long subscriberCount;

        try {
            String storedMessage = jsonMapper.writeValueAsString(message); // 저장되는 메세지
            String publicMessage = jsonMapper.writeValueAsString(message.toResponse()); // 보여지는 메세지

            subscriberCount = redisTemplate.execute(
                    SAVE_AND_PUBLISH_SCRIPT,
                    List.of(HISTORY_KEY),
                    storedMessage,
                    String.valueOf(maxSize),
                    chatChannelTopic.getTopic(),
                    publicMessage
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

    public Optional<ChatMessage> findStoredMessage(String chatId) {
        return readStoredMessages(maxSize)
                .filter(message -> chatId.equals(message.chatId()))
                .findFirst();
    }

    public boolean hideAndPublish(ChatVisibilityEvent event) {
        Long subscribers;
        try {
            subscribers = redisTemplate.execute(HIDE_AND_PUBLISH_SCRIPT,
                    List.of(HISTORY_KEY, HIDDEN_KEY_PREFIX + event.chatId()),
                    String.valueOf(maxSize), event.chatId(), chatChannelTopic.getTopic(),
                    jsonMapper.writeValueAsString(event), String.valueOf(HIDDEN_TTL.toSeconds()));
        } catch (JacksonException | DataAccessException e) {
            throw new ChatStorageException("채팅 숨김 결과를 확인할 수 없습니다.", e);
        }
        if (Long.valueOf(-2).equals(subscribers)) {
            return false;
        }
        if (subscribers == null || subscribers <= 0) {
            throw new ChatPublishException("채팅 숨김 방송 결과를 확인할 수 없습니다.");
        }
        return true;
    }

    /** 판별기가 문제라고 본 채팅을 가리고 모두에게 알린다. 원문은 기록에 그대로 둔다. */
    public void maskAndPublish(ChatVisibilityEvent event) {
        Long subscribers;
        try {
            subscribers = redisTemplate.execute(MASK_AND_PUBLISH_SCRIPT,
                    List.of(MASKED_KEY_PREFIX + event.chatId()),
                    chatChannelTopic.getTopic(), jsonMapper.writeValueAsString(event),
                    String.valueOf(HIDDEN_TTL.toSeconds()));
        } catch (JacksonException | DataAccessException e) {
            throw new ChatStorageException("채팅 가림 결과를 확인할 수 없습니다.", e);
        }
        // 기존 메시지의 가림 표시는 이미 저장됐다. 구독자가 없어도 경고 기록과 ACK를 진행한다.
        if (subscribers == null || subscribers < 0) {
            throw new ChatPublishException("채팅 가림 방송 결과를 확인할 수 없습니다.");
        }
    }

    public List<ChatMessageResponse> findRecent(int fetchSize) {
        var messages = readStoredMessages(fetchSize).toList();

        if (messages.isEmpty()) {
            return List.of();
        }
        // 앞 절반은 숨김 표시, 뒤 절반은 가림 표시다
        int count = messages.size();
        var marks = redisTemplate.opsForValue().multiGet(Stream.concat(
                messages.stream().map(message -> HIDDEN_KEY_PREFIX + message.chatId()),
                messages.stream().map(message -> MASKED_KEY_PREFIX + message.chatId())).toList());
        if (marks == null) {
            throw new ChatStorageException("숨긴 채팅을 확인할 수 없습니다.", null);
        }
        return IntStream.range(0, count)
                .filter(index -> marks.get(index) == null)
                .mapToObj(index -> marks.get(count + index) == null
                        ? messages.get(index).toResponse()
                        : messages.get(index).toMaskedResponse())
                .toList();
    }

    private Stream<ChatMessage> readStoredMessages(int fetchSize) {
        return redisTemplate.opsForList().range(HISTORY_KEY, -Math.min(fetchSize, maxSize), -1)
                .stream()
                .map(json -> jsonMapper.readValue(json, ChatMessage.class));
    }

}
