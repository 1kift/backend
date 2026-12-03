package io.github.kift.server.chat.security;

import java.security.Principal;
import java.time.Instant;

/**
 * STOMP CONNECT 때 access 토큰으로 인증된 사용자.
 * server-chat 은 DB 가 없으므로 토큰 claims(email, nickname, exp)만으로 만든다.
 *
 * 토큰은 CONNECT 때 한 번만 검증하므로, 만료 시각(expiresAt)을 들고 있다가 메시지를 보낼 때마다 확인한다.
 */
public record ChatUser(String email, String nickname, Instant expiresAt) implements Principal {

    @Override
    public String getName() {
        return email;
    }

    public boolean isExpired(Instant now) {
        return !now.isBefore(expiresAt);
    }
}
