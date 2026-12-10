package io.github.kift.server.api.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

// 주문 만료 스케줄러(OrderExpirationScheduler)용
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
