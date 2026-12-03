package io.github.kift.server.chat.config;

import io.github.kift.common.jwt.JWTUtil;
import io.github.kift.server.chat.security.ChatUser;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.stereotype.Component;

/**
 * 클라이언트가 보낸 STOMP 프레임의 인증/인가.
 *
 * <pre>
 * CONNECT   : Authorization: Bearer 토큰이 있으면 검증해서 사용자(ChatUser)를 세션에 묶는다.
 *             토큰이 없으면 익명(읽기 전용)으로 접속한다. 토큰이 잘못됐으면 접속을 거부한다.
 * SEND      : /app/** 만 허용한다. /topic 으로 직접 보내면 컨트롤러를 건너뛰고 방송되므로 막는다.
 *             로그인 여부와 토큰 만료는 ChatController 에서 확인한다 (연결을 끊지 않고 에러 메시지로 알려주기 위해).
 * SUBSCRIBE : /topic/**, /user/** 만 허용한다. (/queue 를 직접 구독하면 남의 개인 메시지를 볼 수 있다)
 * </pre>
 *
 * 여기서 예외를 던지면 클라이언트에 STOMP ERROR 프레임이 가고 연결이 끊긴다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StompAuthChannelInterceptor implements ChannelInterceptor {

    private static final String BEARER_PREFIX = "Bearer ";
    private static final String AUTHORIZATION = "Authorization";

    private final JWTUtil jwtUtil;

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);

        if (accessor == null || accessor.getCommand() == null) {
            return message;
        }

        switch (accessor.getCommand()) {
            case CONNECT -> authenticate(accessor);
            case SEND -> requireDestinationPrefix(accessor, "/app/");
            case SUBSCRIBE -> requireDestinationPrefix(accessor, "/topic/", "/user/");
            default -> {
            }
        }

        return message;
    }

    private void authenticate(StompHeaderAccessor accessor) {
        String header = accessor.getFirstNativeHeader(AUTHORIZATION);

        if (header == null) {
            return; // 익명 접속 (읽기 전용)
        }

        if (!header.startsWith(BEARER_PREFIX)) {
            throw new MessageDeliveryException("유효하지 않은 인증 정보입니다.");
        }

        try {
            Claims claims = jwtUtil.parseAccessToken(header.substring(BEARER_PREFIX.length()).trim());
            String nickname = claims.get(JWTUtil.CLAIM_NICKNAME, String.class);

            if (nickname == null || nickname.isBlank()) {
                throw new JwtException("토큰에 nickname 이 없습니다.");
            }
            // 만료 시각은 SEND 때마다 ChatController 가 확인한다. 없으면 만료를 확인할 수 없으므로 거부한다.
            if (claims.getExpiration() == null) {
                throw new JwtException("토큰에 exp 가 없습니다.");
            }

            accessor.setUser(new ChatUser(claims.getSubject(), nickname, claims.getExpiration().toInstant()));

        } catch (JwtException | IllegalArgumentException e) {
            log.debug("STOMP CONNECT 토큰 검증 실패: {}", e.getMessage());
            throw new MessageDeliveryException("유효하지 않거나 만료된 토큰입니다.");
        }
    }

    private void requireDestinationPrefix(StompHeaderAccessor accessor, String... allowedPrefixes) {
        String destination = accessor.getDestination();

        if (destination != null) {
            for (String prefix : allowedPrefixes) {
                if (destination.startsWith(prefix)) {
                    return;
                }
            }
        }

        throw new MessageDeliveryException("허용되지 않은 목적지입니다: " + destination);
    }
}
