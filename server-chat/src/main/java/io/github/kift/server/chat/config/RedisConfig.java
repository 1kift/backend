package io.github.kift.server.chat.config;

import io.github.kift.server.chat.message.redis.ChatRedisSubscriber;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

@Slf4j
@Configuration
public class RedisConfig {

    @Bean
    public ChannelTopic chatChannelTopic() {
        return new ChannelTopic("chat:broadcast");
    }

    @Bean
    public RedisMessageListenerContainer redisMessageListenerContainer(
            RedisConnectionFactory connectionFactory,
            ChatRedisSubscriber subscriber,
            ChannelTopic chatChannelTopic) {

        RedisMessageListenerContainer container = new RedisMessageListenerContainer();

        container.setConnectionFactory(connectionFactory);

        container.addMessageListener(subscriber, chatChannelTopic);

        // 메시지 수신 처리 중 발생한 미처리 예외
        container.setErrorHandler(error ->
                log.error(
                        "Redis Listener 메시지 처리 실패: {}",
                        error.getClass().getSimpleName()
                )
        );

        // 구독 연결 복구 시도 간격
        container.setRecoveryInterval(5000L);

        return container;
    }
}
