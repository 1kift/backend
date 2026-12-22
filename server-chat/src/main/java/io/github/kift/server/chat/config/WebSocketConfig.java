package io.github.kift.server.chat.config;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

// Spring 환경 설정 클래스
@Configuration
// WebSocket 기반 STOMP 메시징 활성화
@EnableWebSocketMessageBroker
@RequiredArgsConstructor
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private final StompAuthChannelInterceptor stompAuthChannelInterceptor;

    // 메시지 처리 및 전달 경로 설정
    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry){

        //Simple Broker 활성화
        // /topic로 시작하는 목적지의 구독자에게 메시지 전달
        registry.enableSimpleBroker("/topic", "/queue");

        // /app으로 시작하는 메시지는 컨트롤러에서 처리
        registry.setApplicationDestinationPrefixes("/app");

        // 동일 클라이언트 세션의 메시지 발행 순서 보존
        registry.setPreservePublishOrder(true);

    }

    // Websocket 접속 주소 설정
    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry){
        //클라이언트가 WebSocket으로 접속할 주소
        registry.addEndpoint("/ws/chat");

        // 동일 WebSocket 세션의 메시지 수신 처리 순서 보장
        registry.setPreserveReceiveOrder(true);
    }

    // 클라이언트가 보낸 STOMP 프레임의 인증/인가 (CONNECT 토큰 검증, SEND/SUBSCRIBE 목적지 제한)
    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(stompAuthChannelInterceptor);
    }
}
