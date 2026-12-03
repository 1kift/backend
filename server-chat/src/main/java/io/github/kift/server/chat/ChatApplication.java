package io.github.kift.server.chat;


import io.github.kift.common.security.config.JwtConfig;
import io.github.kift.common.web.config.WebConfig;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

@Import({WebConfig.class, JwtConfig.class})
@SpringBootApplication
public class ChatApplication {

    static void main(String[] args) {
        SpringApplication.run(ChatApplication.class, args);
    }

}
