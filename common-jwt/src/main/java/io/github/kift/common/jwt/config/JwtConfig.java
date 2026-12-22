package io.github.kift.common.jwt.config;

import io.github.kift.common.jwt.JWTUtil;
import io.github.kift.common.jwt.JwtProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * common-jwt 모듈의 진입점.
 * 각 서버(server-api, server-chat)에서 {@code @Import(JwtConfig.class)} 로 가져다 쓴다.
 * (domain 모듈의 JpaConfig 와 같은 방식)
 */
@Configuration
@EnableConfigurationProperties(JwtProperties.class)
public class JwtConfig {

    @Bean
    public JWTUtil jwtUtil(JwtProperties jwtProperties) {
        return new JWTUtil(jwtProperties);
    }
}
