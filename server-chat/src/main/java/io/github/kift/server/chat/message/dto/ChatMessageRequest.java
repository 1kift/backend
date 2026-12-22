package io.github.kift.server.chat.message.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 채팅 전송 요청. 작성자 정보는 인증된 회원 PK로 서버에서 조회한다.
 */
@Getter
@NoArgsConstructor
public class ChatMessageRequest {

    @NotBlank(message = "채팅 메시지를 입력해 주세요.")
    @Size(max = 255, message = "채팅 메시지는 255자 이하여야 합니다.")
    private String content;
}
