package io.github.kift.server.chat.moderation;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.common.web.exception.CommonErrorCode;
import io.github.kift.domain.chat.entity.ChatEntity;
import io.github.kift.domain.chat.entity.ChatSanctionEntity;
import io.github.kift.domain.chat.entity.SanctionReason;
import io.github.kift.domain.chat.entity.SanctionType;
import io.github.kift.domain.chat.repository.ChatRepository;
import io.github.kift.domain.chat.repository.ChatSanctionRepository;
import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.entity.UserRole;
import io.github.kift.domain.user.repository.UserRepository;
import io.github.kift.server.chat.exception.ChatRateLimitedException;
import io.github.kift.server.chat.exception.ChatUnauthorizedException;
import io.github.kift.server.chat.message.dto.ChatMessage;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class ChatSanctionService {

    private static final long WARNING_SECONDS = 30; // 욕설 이외 경고의 전송 제한 시간
    private static final long BAN_THRESHOLD = 3; // 욕설 누적과 그 외 당일 경고는 따로 계산한다.
    private static final Comparator<ChatSanctionEntity> SEVERITY = Comparator
            .comparing((ChatSanctionEntity sanction) -> sanction.getSanctionType() == SanctionType.BAN)
            .thenComparing(ChatSanctionEntity::getId);

    private final ChatRepository evidence;
    private final ChatSanctionRepository sanctions;
    private final UserRepository users;
    private final EntityManager entityManager;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    // The sanction query must see commits made after the preceding member query.
    @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
    public UserEntity requireEligibleSender(Long userId) {
        UserEntity member = users.findByIdAndDeletedFalse(userId)
                .orElseThrow(ChatUnauthorizedException::new);
        if (member.getRole() != UserRole.ADMIN) {
            requireCanSend(userId, LocalDateTime.now(clock));
        }
        return member;
    }

    @Transactional(noRollbackFor = ChatRateLimitedException.class)
    public ChatMessage handleSpam(ChatMessage message) {
        UserEntity member = lockMember(message.userId());
        if (member == null || member.isDeleted()) {
            throw new ChatUnauthorizedException();
        }
        if (member.getRole() == UserRole.ADMIN) {
            return new ChatMessage(message.chatId(), message.userId(), member.getNickname(), member.getRole(),
                    message.content(), message.createdAt());
        }
        requireCanSend(message.userId(), LocalDateTime.now(clock));
        // The transaction interceptor commits the sanction before delivering the private error.
        throw ChatRateLimitedException.issued(issue(saveEvidence(message), SanctionType.WARNING, SanctionReason.SPAM));
    }

    /** 워커 재시도, 여러 서버의 동시 처리, 관리자의 중복 요청 모두 회원 잠금 아래에서 확인한다. */
    @Transactional
    public void recordDetectedAbuse(ChatMessage message) {
        UserEntity member = lockMember(message.userId());
        if (member == null || member.isDeleted() || member.getRole() == UserRole.ADMIN
                || evidence.findByChatId(message.chatId()).isPresent()) {
            return;
        }
        if (sanctions.findActive(member.getId(), LocalDateTime.now(clock)).stream()
                .anyMatch(s -> s.getSanctionType() == SanctionType.BAN)) {
            return;
        }
        issueAbuseWarning(member, saveEvidence(message));
    }

    @Transactional
    public ChatSanctionEntity recordManual(ChatMessage target, SanctionType type, SanctionReason reason) {
        UserEntity member = lockMember(target.userId());
        if (member == null) {
            throw new BusinessException(CommonErrorCode.NOT_FOUND);
        }
        if (member.getRole() == UserRole.ADMIN) {
            throw new BusinessException(CommonErrorCode.FORBIDDEN, "관리자에게는 채팅 경고 또는 정지를 적용할 수 없습니다.");
        }
        var duplicate = evidence.findByChatId(target.chatId())
                .flatMap(record -> sanctions.findFirstByEvidenceIdAndSanctionTypeOrderByIdDesc(record.getId(), type));
        if (duplicate.isPresent()) {
            ChatSanctionEntity existing = duplicate.get();
            return type == SanctionType.WARNING
                    ? sanctions.findFirstByEvidenceIdAndSanctionTypeOrderByIdDesc(existing.getEvidenceId(), SanctionType.BAN)
                            .orElse(existing)
                    : existing;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (sanctions.findActive(target.userId(), now).stream()
                .anyMatch(sanction -> sanction.getSanctionType() == SanctionType.BAN)) {
            throw new BusinessException(CommonErrorCode.CONFLICT, "이미 채팅이 정지된 회원입니다.");
        }
        if (type == SanctionType.WARNING && reason == SanctionReason.ABUSE) {
            return issueAbuseWarning(member, saveEvidence(target));
        }
        return issue(saveEvidence(target), type, reason);
    }

    @Transactional
    public ChatSanctionEntity revoke(Long sanctionId) {
        // Locate the owner before taking the user lock, then reload the sanction with a current read.
        Long userId = sanctions.findEvidenceUserId(sanctionId)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.NOT_FOUND));
        if (lockMember(userId) == null) {
            throw new BusinessException(CommonErrorCode.NOT_FOUND);
        }
        ChatSanctionEntity sanction = entityManager.find(ChatSanctionEntity.class, sanctionId, LockModeType.PESSIMISTIC_WRITE);
        if (sanction == null) {
            throw new BusinessException(CommonErrorCode.NOT_FOUND);
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (sanction.getRevokedAt() != null) {
            return sanction;
        }
        if (!sanction.isActiveAt(now)) {
            throw new BusinessException(CommonErrorCode.CONFLICT, "이미 만료된 제재입니다.");
        }
        if (sanction.getSanctionType() == SanctionType.BAN && sanction.getReason() == SanctionReason.ABUSE) {
            sanctions.findActive(userId, now).forEach(active -> active.finishAbuseStrike(now));
        }
        sanction.revoke(now);
        return sanctions.saveAndFlush(sanction);
    }

    @Transactional
    public void purgeEnded(Long userId, LocalDateTime cutoff) {
        lockMember(userId);
        var ended = sanctions.findEndedBefore(userId, cutoff);
        if (ended.isEmpty()) {
            return;
        }
        var evidenceIds = ended.stream().map(ChatSanctionEntity::getEvidenceId).distinct().toList();
        sanctions.deleteAll(ended);
        sanctions.flush();
        for (Long evidenceId : evidenceIds) {
            if (!sanctions.existsByEvidenceId(evidenceId)) {
                evidence.deleteById(evidenceId);
            }
        }
    }

    private UserEntity lockMember(Long userId) {
        return entityManager.find(UserEntity.class, userId, LockModeType.PESSIMISTIC_WRITE);
    }

    private void requireCanSend(Long userId, LocalDateTime now) {
        sanctions.findActive(userId, now).stream().filter(s -> !s.isAbuseStrike()).max(SEVERITY).ifPresent(sanction -> {
            throw ChatRateLimitedException.active(sanction);
        });
    }

    private ChatEntity saveEvidence(ChatMessage message) {
        return evidence.findByChatId(message.chatId()).orElseGet(() -> evidence.saveAndFlush(
                ChatEntity.create(message.chatId(), message.userId(), message.content(), message.nickname(), message.createdAt())));
    }

    private ChatSanctionEntity issueAbuseWarning(UserEntity member, ChatEntity record) {
        var result = sanctions.saveAndFlush(ChatSanctionEntity.create(
                record.getId(), SanctionType.WARNING, SanctionReason.ABUSE, null));
        long count = sanctions.findActive(member.getId(), LocalDateTime.now(clock)).stream()
                .filter(ChatSanctionEntity::isAbuseStrike).count();
        if (count >= BAN_THRESHOLD) {
            result = sanctions.saveAndFlush(ChatSanctionEntity.create(
                    record.getId(), SanctionType.BAN, SanctionReason.ABUSE, null));
        }
        events.publishEvent(new ChatAbuseNotifications.Notice(member.getEmail(), count, result.getSanctionType()));
        return result;
    }

    private ChatSanctionEntity issue(ChatEntity record, SanctionType type, SanctionReason reason) {
        LocalDateTime expiry = type == SanctionType.WARNING ? LocalDateTime.now(clock).plusSeconds(WARNING_SECONDS) : null;
        ChatSanctionEntity sanction = sanctions.saveAndFlush(ChatSanctionEntity.create(record.getId(), type, reason, expiry));
        if (type == SanctionType.WARNING) {
            var dayStart = Objects.requireNonNull(sanction.getCreatedAt()).toLocalDate().atStartOfDay();
            if (sanctions.countDailyWarnings(record.getUserId(), SanctionType.WARNING, dayStart, dayStart.plusDays(1)) >= BAN_THRESHOLD) {
                return sanctions.saveAndFlush(ChatSanctionEntity.create(record.getId(), SanctionType.BAN, reason, null));
            }
        }
        return sanction;
    }
}
