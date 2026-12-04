package io.github.kift.server.chat.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.AuditorAware;

import java.util.Optional;

@Configuration(proxyBeanMethods = false)
public class ChatAuditConfig {

    private static final long SYSTEM_ID = 0L;

    @Bean
    AuditorAware<Long> systemAuditor() {
        return () -> Optional.of(SYSTEM_ID);
    }
}
