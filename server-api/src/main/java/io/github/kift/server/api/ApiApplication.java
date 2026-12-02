package io.github.kift.server.api;

import io.github.kift.common.security.config.JwtConfig;
import io.github.kift.common.web.config.WebConfig;
import io.github.kift.domain.config.JpaConfig;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

@Import({JpaConfig.class, JwtConfig.class, WebConfig.class})
@SpringBootApplication
public class ApiApplication {

    static void main(String[] args) {
        SpringApplication.run(ApiApplication.class, args);
    }
}
