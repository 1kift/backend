package io.github.kift.domain.chat.entity;

import io.github.kift.domain.user.entity.UserEntity;
import jakarta.persistence.*;
import lombok.Getter;

import java.time.LocalDateTime;

@Entity
@Getter
public class ChatEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true, columnDefinition = "CHAR(36)", nullable = false)
    private String chatId;

//    @ManyToOne(fecth = FetchType.LAZY)
//    @JoinColumn(name = "event_id", nullable = false)
//    private EventEnity event;

//    @ManyToOne(fecth = FetchType.LAZY)
//    @JoinColumn(name = "user_id", nullable = false)
//    private UserEntity user;

    @Column(columnDefinition = "VARCHAR(255)", nullable = false)
    private String content;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", nullable = false)
    private UserEntity crateBy;

}
