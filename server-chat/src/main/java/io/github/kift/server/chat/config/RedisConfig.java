package io.github.kift.server.chat.config;

import io.github.kift.server.chat.message.redis.ChatRedisSubscriber;
import io.github.kift.server.chat.moderation.ChatAbuseNotifications;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Slf4j
@Configuration
public class RedisConfig {

    @Bean
    public ChannelTopic chatChannelTopic() {
        return new ChannelTopic("chat:broadcast");
    } // payment에도 쓸 수 있고 event에도 쓸 수 있다.

    // Redis 수신 메시지 순차 처리를 위한 Executor
    @Bean
    public ThreadPoolTaskExecutor redisMessageExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();

        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setThreadNamePrefix("redis-message-");

        return executor;
    }

    // Redis 구독 연결 관리를 위한 별도 Executor
    @Bean
    public SimpleAsyncTaskExecutor redisSubscriptionExecutor() {
        return new SimpleAsyncTaskExecutor("redis-subscription-");
    }

    @Bean
    public RedisMessageListenerContainer redisMessageListenerContainer(
            RedisConnectionFactory connectionFactory,
            ChatRedisSubscriber subscriber,
            ChatAbuseNotifications abuseNotifications,
            ChannelTopic chatChannelTopic,
            @Qualifier("redisMessageExecutor")
            ThreadPoolTaskExecutor redisMessageExecutor,
            @Qualifier("redisSubscriptionExecutor")
            SimpleAsyncTaskExecutor redisSubscriptionExecutor) {

        RedisMessageListenerContainer container = new RedisMessageListenerContainer();

        container.setConnectionFactory(connectionFactory);

        container.addMessageListener(subscriber, chatChannelTopic);
        container.addMessageListener(abuseNotifications, ChatAbuseNotifications.TOPIC);

        // 메시지 수신 처리 중 발생한 미처리 예외
        container.setErrorHandler(error ->
                log.error(
                        "Redis Listener 메시지 처리 실패: {}",
                        error.getClass().getSimpleName()
                )
        );

        // Redis 수신 메시지 순차 처리
        container.setTaskExecutor(redisMessageExecutor);

        // Redis 구독 연결과 메시지 처리 스레드 분리
        container.setSubscriptionExecutor(redisSubscriptionExecutor);

        // 구독 연결 복구 시도 간격
        container.setRecoveryInterval(5000L);

        return container;
    }
}
