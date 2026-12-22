package io.github.kift.server.chat.config;

import io.github.kift.server.chat.security.ChatAdminAuthInterceptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.auditing.AuditingHandler;
import org.springframework.data.domain.AuditorAware;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;

@Configuration(proxyBeanMethods = false)
public class ChatAuditConfig {

    private static final long SYSTEM_ID = 0L;

    @Bean
    AuditorAware<Long> chatAuditor() {
        return () -> {
            if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                    && attributes.getRequest().getAttribute(ChatAdminAuthInterceptor.ADMIN_ID) instanceof Long adminId) {
                return Optional.of(adminId);
            }
            return Optional.of(SYSTEM_ID);
        };
    }

    @Bean
    Clock chatClock() {
        return Clock.system(ZoneId.of("Asia/Seoul"));
    }

    @Bean
    static BeanPostProcessor chatAuditingClock(ObjectProvider<Clock> clocks) {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessBeforeInitialization(Object bean, String name) {
                if (bean instanceof AuditingHandler handler) {
                    handler.setDateTimeProvider(() -> Optional.of(LocalDateTime.now(clocks.getObject())));
                }
                return bean;
            }
        };
    }
}
