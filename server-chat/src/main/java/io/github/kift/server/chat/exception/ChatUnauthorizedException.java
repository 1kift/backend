package io.github.kift.server.chat.exception;

/**
 * 로그인하지 않은(토큰 없이 CONNECT 한) 사용자가 채팅을 보내려고 할 때.
 * 연결은 유지하고 /user/queue/errors 로 알려준다.
 */
public class ChatUnauthorizedException extends RuntimeException {

    public ChatUnauthorizedException() {
        super("로그인 후 채팅을 보낼 수 있습니다.");
    }
}
