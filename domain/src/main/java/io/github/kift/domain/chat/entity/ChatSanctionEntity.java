package io.github.kift.domain.chat.entity;

import io.github.kift.domain.common.BaseEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Table(name = "chat_sanction")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Getter
public class ChatSanctionEntity extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(columnDefinition = "BIGINT", nullable = false)
    private Long evidenceId;

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "VARCHAR(20)", nullable = false)
    private SanctionType sanctionType;

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "VARCHAR(30)", nullable = false)
    private SanctionReason reason;

    @Column
    private LocalDateTime expiresAt;

    @Column
    private LocalDateTime revokedAt;

    public static ChatSanctionEntity create(
            Long evidenceId,
            SanctionType sanctionType,
            SanctionReason reason,
            LocalDateTime expiresAt) {

        ChatSanctionEntity sanction = new ChatSanctionEntity();

        sanction.evidenceId = evidenceId;
        sanction.sanctionType = sanctionType;
        sanction.reason = reason;
        sanction.expiresAt = expiresAt;

        return sanction;
    }
}