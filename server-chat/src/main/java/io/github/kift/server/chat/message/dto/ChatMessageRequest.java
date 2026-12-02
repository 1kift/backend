package io.github.kift.server.chat.message.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
public class ChatMessageRequest {

    @NotBlank(message = "닉네임을 입력해 주세요.")
    @Size(max = 20, message = "닉네임은 20자 이하여야 합니다.")
    private String nickname;

    @NotBlank(message = "채팅 메시지를 입력해 주세요.")
    @Size(max = 255, message = "채팅 메시지는 255자 이하여야 합니다.")
    private String content;
}
