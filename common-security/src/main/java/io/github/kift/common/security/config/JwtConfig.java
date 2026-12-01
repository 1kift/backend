package io.github.kift.common.security.config;

import io.github.kift.common.security.jwt.JWTUtil;
import io.github.kift.common.security.jwt.JwtProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * common-security 모듈의 진입점.
 * 각 서버(server-api, server-chat)에서 {@code @Import(JwtConfig.class)} 로 가져다 쓴다.
 * (domain 모듈의 JpaConfig 와 같은 방식)
 *
 * 필터(JWTVerificationFilter 등)는 일부러 Bean 으로 등록하지 않는다.
 * Filter 를 Bean 으로 등록하면 Spring Boot 가 서블릿 필터로도 자동 등록해서
 * Security 필터 체인 밖에서 한 번 더 실행되기 때문. SecurityConfig 에서 new 로 생성해서 넣는다.
 */
@Configuration
@EnableConfigurationProperties(JwtProperties.class)
public class JwtConfig {

    @Bean
    public JWTUtil jwtUtil(JwtProperties jwtProperties) {
        return new JWTUtil(jwtProperties);
    }
}
