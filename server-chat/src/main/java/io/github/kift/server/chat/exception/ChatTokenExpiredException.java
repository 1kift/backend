package io.github.kift.server.chat.exception;

/**
 * 접속(CONNECT) 때 쓴 access 토큰이 만료된 뒤에 채팅을 보내려고 할 때.
 * 연결은 유지하고(읽기는 계속 가능) /user/queue/errors 로 알려준다. 다시 로그인한 토큰으로 재접속해야 보낼 수 있다.
 */
public class ChatTokenExpiredException extends RuntimeException {

    public ChatTokenExpiredException() {
        super("로그인이 만료되었습니다. 다시 로그인한 뒤 접속해 주세요.");
    }
}
