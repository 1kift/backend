package io.github.kift.domain.chat.entity;

import io.github.kift.domain.common.BaseEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Table(name = "chat")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Getter
public class ChatEntity extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true, columnDefinition = "CHAR(36)", nullable = false)
    private String chatId;

    @Column(columnDefinition = "BIGINT", nullable = false)
    private Long userId;

    @Column(columnDefinition = "VARCHAR(255)", nullable = false)
    private String content;

    @Column(columnDefinition = "VARCHAR(20)", nullable = false)
    private String nickname;

    // 실제 채팅 작성 시간
    @Column(nullable = false)
    private LocalDateTime sentAt;

    // 문제 채팅 증거 생성
    public static ChatEntity create(
            String chatId,
            Long userId,
            String content,
            String nickname,
            LocalDateTime sentAt) {

        ChatEntity chat = new ChatEntity();

        chat.chatId = chatId;
        chat.userId = userId;
        chat.content = content;
        chat.nickname = nickname;
        chat.sentAt = sentAt;

        return chat;
    }
}