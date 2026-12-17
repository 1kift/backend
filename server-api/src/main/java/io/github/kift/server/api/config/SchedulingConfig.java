package io.github.kift.server.api.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

// 주문 만료 처리와 만료된 Refresh Token 정리
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
