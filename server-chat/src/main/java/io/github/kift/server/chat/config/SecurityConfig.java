package io.github.kift.server.chat.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * HTTP 요청용 보안 설정.
 *
 * 채팅 인증/인가는 HTTP 필터가 아니라 STOMP 인터셉터(StompAuthChannelInterceptor)에서 한다.
 * 브라우저 WebSocket 은 handshake 에 Authorization 헤더를 붙일 수 없고, 연결 후의 STOMP 프레임은 HTTP 필터를 거치지 않기 때문.
 * 여기서는 spring-security 기본 설정이 모든 HTTP 요청을 막지 않도록 필요한 경로만 열어 둔다.
 */
@Configuration
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) {
        http.csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(authorize ->
                        authorize
                                .requestMatchers("/error").permitAll()
                                // WebSocket handshake. 토큰 검증은 STOMP CONNECT 에서 한다.
                                .requestMatchers("/ws/chat", "/ws/chat/**").permitAll()
                                // 채팅 내역은 비로그인도 볼 수 있다.
                                .requestMatchers(HttpMethod.GET, "/api/v1/chats").permitAll()
                                // 개발용 테스트 페이지
                                .requestMatchers(HttpMethod.GET, "/chat-test.html").permitAll()
                                .anyRequest().denyAll());

        return http.build();
    }
}
