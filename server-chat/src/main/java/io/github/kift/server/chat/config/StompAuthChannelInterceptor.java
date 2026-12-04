package io.github.kift.server.chat.config;

import io.github.kift.common.jwt.JWTUtil;
import io.github.kift.domain.user.repository.UserRepository;
import io.github.kift.server.chat.message.dto.ChatVisibilityEvent;
import io.github.kift.server.chat.security.ChatUser;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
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
 * SEND      : /app/chat/send 만 허용한다.
 *             로그인 여부와 토큰 만료는 ChatController 에서 확인한다 (연결을 끊지 않고 에러 메시지로 알려주기 위해).
 * SUBSCRIBE : 공개 채팅과 자신의 세션 오류만 구독할 수 있다.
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
    private final UserRepository userRepository;

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);

        if (accessor == null || accessor.getCommand() == null) {
            return message;
        }

        switch (accessor.getCommand()) {
            case CONNECT, STOMP -> authenticate(accessor);
            case SEND -> requireDestination(accessor, "/app/chat/send");
            case SUBSCRIBE -> requireDestination(accessor, "/topic/chat", ChatVisibilityEvent.DESTINATION, "/user/queue/errors");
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

            String email = claims.getSubject();
            Long userId = userRepository.findByEmailAndDeletedFalse(email)
                    .orElseThrow(() -> new JwtException("활성 회원이 아닙니다."))
                    .getId();
            accessor.setUser(new ChatUser(userId, email, claims.getExpiration().toInstant()));

        } catch (JwtException | IllegalArgumentException e) {
            log.debug("STOMP CONNECT 토큰 검증 실패: {}", e.getClass().getSimpleName());
            throw new MessageDeliveryException("유효하지 않거나 만료된 토큰입니다.");
        } catch (DataAccessException e) {
            log.warn("STOMP CONNECT 회원 조회 실패: {}", e.getClass().getSimpleName());
            throw new MessageDeliveryException("회원 인증을 확인할 수 없습니다.");
        }
    }

    private void requireDestination(StompHeaderAccessor accessor, String... allowedDestinations) {
        String destination = accessor.getDestination();

        for (String allowed : allowedDestinations) {
            if (allowed.equals(destination)) {
                return;
            }
        }

        throw new MessageDeliveryException("허용되지 않은 목적지입니다.");
    }
}
