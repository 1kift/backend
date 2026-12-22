package io.github.kift.server.chat;


import io.github.kift.common.jwt.config.JwtConfig;
import io.github.kift.common.web.config.WebConfig;
import io.github.kift.domain.config.JpaConfig;
import io.github.kift.server.chat.config.ChatModerationProperties;
import io.github.kift.server.chat.config.ChatRateLimitProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;

@Import({WebConfig.class, JwtConfig.class, JpaConfig.class})
@EnableConfigurationProperties({ChatRateLimitProperties.class, ChatModerationProperties.class})
@EnableScheduling
@SpringBootApplication
public class ChatApplication {

    static void main(String[] args) {
        SpringApplication.run(ChatApplication.class, args);
    }

}
