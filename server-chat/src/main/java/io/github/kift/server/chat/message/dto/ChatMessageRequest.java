package io.github.kift.server.chat.message.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 채팅 전송 요청. 작성자 닉네임은 받지 않고, CONNECT 때 인증된 토큰의 nickname 을 쓴다 (사칭 방지).
 */
@Getter
@NoArgsConstructor
public class ChatMessageRequest {

    @NotBlank(message = "채팅 메시지를 입력해 주세요.")
    @Size(max = 255, message = "채팅 메시지는 255자 이하여야 합니다.")
    private String content;
}
