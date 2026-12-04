package io.github.kift.server.chat.config;

import io.github.kift.common.jwt.JWTUtil;
import io.github.kift.common.jwt.JwtProperties;
import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.repository.UserRepository;
import io.github.kift.server.chat.security.ChatUser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;

import java.time.Instant;
import java.util.Date;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StompAuthChannelInterceptorTest {

    static final String SECRET = "a2lmdC10ZXN0LXNlY3JldC1rZXktMDEyMzQ1Njc4OWFiY2RlZg==";
    static final String OTHER_SECRET = "YW5vdGhlci1zZWNyZXQta2V5LTAxMjM0NTY3ODlhYmNkZWZnaA==";

    private final JWTUtil jwtUtil = new JWTUtil(new JwtProperties(30, 60, SECRET));
    private final UserRepository users = mock(UserRepository.class);
    private final StompAuthChannelInterceptor interceptor = new StompAuthChannelInterceptor(jwtUtil, users);
    private final MessageChannel channel = mock(MessageChannel.class);

    // ---------- CONNECT ----------

    @Test
    void CONNECT_시_유효한_토큰이면_토큰의_사용자로_인증한다() {
        String token = jwtUtil.createAccessToken("user@kift.io", "홍길동", "길동", "USER");
        StompHeaderAccessor accessor = connect("Bearer " + token);
        UserEntity member = mock(UserEntity.class);
        when(member.getId()).thenReturn(17L);
        when(users.findByEmailAndDeletedFalse("user@kift.io")).thenReturn(Optional.of(member));

        interceptor.preSend(message(accessor), channel);

        assertThat(accessor.getUser()).isInstanceOfSatisfying(ChatUser.class, user -> {
            assertThat(user.email()).isEqualTo("user@kift.io");
            assertThat(user.userId()).isEqualTo(17L);
            // 토큰의 exp 를 그대로 들고 있어야 SEND 때 만료를 확인할 수 있다 (jwtUtil access 만료 30분)
            assertThat(user.expiresAt()).isEqualTo(jwtUtil.parseAccessToken(token).getExpiration().toInstant());
            assertThat(user.isExpired(Instant.now())).isFalse();
        });
    }

    @Test
    void CONNECT_시_활성_회원이_없으면_유효한_토큰이어도_접속을_거부한다() {
        String token = jwtUtil.createAccessToken("user@kift.io", "홍길동", "길동", "USER");
        assertRejected(connect("Bearer " + token));
    }

    @Test
    void CONNECT_시_exp_가_없는_토큰이면_접속을_거부한다() {
        String noExp = Jwts.builder()
                .subject("user@kift.io")
                .claim(JWTUtil.CLAIM_TYPE, "access")
                .claim(JWTUtil.CLAIM_NICKNAME, "길동")
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(SECRET)))
                .compact();

        assertRejected(connect("Bearer " + noExp));
    }

    @Test
    void CONNECT_시_토큰이_없으면_익명으로_접속한다() {
        StompHeaderAccessor accessor = connect(null);

        interceptor.preSend(message(accessor), channel);

        assertThat(accessor.getUser()).isNull();
    }

    @Test
    void CONNECT_시_만료된_관리자_토큰이면_접속을_거부한다() {
        String expired = Jwts.builder()
                .subject("admin@example.test")
                .claim(JWTUtil.CLAIM_TYPE, "access")
                .claim(JWTUtil.CLAIM_NICKNAME, "관리자")
                .claim(JWTUtil.CLAIM_ROLE, "ADMIN")
                .expiration(Date.from(Instant.now().minusSeconds(60)))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(SECRET)))
                .compact();

        assertRejected(connect("Bearer " + expired));
    }

    @Test
    void CONNECT_시_다른_키로_서명한_관리자_토큰이면_접속을_거부한다() {
        JWTUtil other = new JWTUtil(new JwtProperties(30, 60, OTHER_SECRET));
        String forged = other.createAccessToken("admin@example.test", "관리자", "관리자", "ADMIN");

        assertRejected(connect("Bearer " + forged));
    }

    @Test
    void CONNECT_시_refresh_토큰이면_접속을_거부한다() {
        assertRejected(connect("Bearer " + jwtUtil.createRefreshToken("user@kift.io")));
    }

    @Test
    void CONNECT_시_nickname_이_없는_토큰이면_접속을_거부한다() {
        String noNickname = Jwts.builder()
                .subject("user@kift.io")
                .claim(JWTUtil.CLAIM_TYPE, "access")
                .expiration(Date.from(Instant.now().plusSeconds(60)))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(SECRET)))
                .compact();

        assertRejected(connect("Bearer " + noNickname));
    }

    @Test
    void CONNECT_시_Bearer_형식이_아니면_접속을_거부한다() {
        String token = jwtUtil.createAccessToken("user@kift.io", "홍길동", "길동", "USER");

        assertRejected(connect(token));
    }

    // ---------- SEND ----------

    @Test
    void SEND_는_app_목적지만_허용한다() {
        interceptor.preSend(message(withDestination(StompCommand.SEND, "/app/chat/send")), channel);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/topic/chat", "/queue/errors", "/user/queue/errors", "/app/admin/notice"})
    void SEND_로_브로커_목적지에_직접_보내면_거부한다(String destination) {
        assertRejected(withDestination(StompCommand.SEND, destination));
    }

    // ---------- SUBSCRIBE ----------

    @ParameterizedTest
    @ValueSource(strings = {"/topic/chat", "/user/queue/errors"})
    void SUBSCRIBE_는_topic_과_user_목적지를_허용한다(String destination) {
        interceptor.preSend(message(withDestination(StompCommand.SUBSCRIBE, destination)), channel);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/queue/errors-user1234", "/app/chat/send", "/topic/admin", "/user/queue/private"})
    void SUBSCRIBE_로_다른_목적지를_구독하면_거부한다(String destination) {
        assertRejected(withDestination(StompCommand.SUBSCRIBE, destination));
    }

    // ---------- helpers ----------

    private static StompHeaderAccessor connect(String authorization) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        if (authorization != null) {
            accessor.setNativeHeader("Authorization", authorization);
        }
        accessor.setLeaveMutable(true);
        return accessor;
    }

    private static StompHeaderAccessor withDestination(StompCommand command, String destination) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        accessor.setDestination(destination);
        accessor.setLeaveMutable(true);
        return accessor;
    }

    private static Message<byte[]> message(StompHeaderAccessor accessor) {
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private void assertRejected(StompHeaderAccessor accessor) {
        assertThatThrownBy(() -> interceptor.preSend(message(accessor), channel))
                .isInstanceOf(MessageDeliveryException.class);
        assertThat(accessor.getUser()).isNull();
    }
}
