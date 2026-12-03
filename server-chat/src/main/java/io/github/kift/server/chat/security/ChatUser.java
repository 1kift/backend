package io.github.kift.server.chat.security;

import java.security.Principal;

/**
 * STOMP CONNECT 때 access 토큰으로 인증된 사용자.
 * server-chat 은 DB 가 없으므로 토큰 claims(email, nickname)만으로 만든다.
 */
public record ChatUser(String email, String nickname) implements Principal {

    @Override
    public String getName() {
        return email;
    }
}
