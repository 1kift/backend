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

    public boolean isActiveAt(LocalDateTime now) {
        return revokedAt == null && (expiresAt == null || expiresAt.isAfter(now));
    }

    // 만료 없는 욕설 경고는 누적만 한다. 기존 30초 경고와 정지는 전송을 막는다.
    public boolean isAbuseStrike() {
        return sanctionType == SanctionType.WARNING && reason == SanctionReason.ABUSE && expiresAt == null;
    }

    public void finishAbuseStrike(LocalDateTime now) {
        if (isAbuseStrike()) {
            expiresAt = now;
        }
    }

    public void revoke(LocalDateTime now) {
        this.revokedAt = now;
    }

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
