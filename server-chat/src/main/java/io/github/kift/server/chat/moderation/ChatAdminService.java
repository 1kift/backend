package io.github.kift.server.chat.moderation;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.common.web.exception.CommonErrorCode;
import io.github.kift.common.web.response.PageResponse;
import io.github.kift.domain.chat.entity.ChatEntity;
import io.github.kift.domain.chat.entity.ChatSanctionEntity;
import io.github.kift.domain.chat.entity.SanctionReason;
import io.github.kift.domain.chat.entity.SanctionType;
import io.github.kift.domain.chat.repository.ChatRepository;
import io.github.kift.domain.chat.repository.ChatSanctionRepository;
import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.repository.UserRepository;
import io.github.kift.server.chat.message.dto.ChatMessage;
import io.github.kift.server.chat.message.dto.ChatVisibilityEvent;
import io.github.kift.server.chat.message.repository.ChatHistoryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ChatAdminService {

    private final ChatHistoryRepository redisHistory;
    private final ChatSanctionService sanctionService;
    private final ChatSanctionRepository sanctions;
    private final ChatRepository evidence;
    private final UserRepository users;
    private final Clock clock;

    public SanctionView sanction(String chatId, SanctionType type, SanctionReason reason) {
        ChatMessage target = redisHistory.findStoredMessage(chatId)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.NOT_FOUND, "보관 중인 채팅을 찾을 수 없습니다."));
        if (target.userId() == null || target.userId() <= 0 || target.nickname() == null
                || target.content() == null || target.createdAt() == null) {
            throw new BusinessException(CommonErrorCode.CONFLICT, "작성자와 원본을 확인할 수 없어 제재 증거로 사용할 수 없습니다.");
        }
        return toView(sanctionService.recordManual(target, type, reason));
    }

    public SanctionView revoke(Long sanctionId) {
        return toView(sanctionService.revoke(sanctionId));
    }

    @Transactional(readOnly = true)
    public PageResponse<SanctionView> list(boolean activeOnly, Long userId, int page, int size) {
        LocalDateTime now = LocalDateTime.now(clock);
        var paging = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "id"));
        var result = activeOnly ? sanctions.findActiveUsers(userId, now, SanctionType.BAN, paging)
                : sanctions.findHistory(userId, paging);
        var evidenceById = evidence.findAllById(result.stream().map(ChatSanctionEntity::getEvidenceId).distinct().toList())
                .stream().collect(Collectors.toMap(ChatEntity::getId, Function.identity()));
        var members = users.findAllById(evidenceById.values().stream().map(ChatEntity::getUserId).distinct().toList())
                .stream().collect(Collectors.toMap(UserEntity::getId, UserEntity::getNickname));
        var views = result.stream().map(sanction -> {
            ChatEntity record = evidenceById.get(sanction.getEvidenceId());
            if (record == null) {
                throw new BusinessException(CommonErrorCode.INTERNAL_ERROR, "제재 증거가 누락되었습니다.");
            }
            return SanctionView.from(sanction, record, members.getOrDefault(record.getUserId(), record.getNickname()), now);
        }).toList();
        return PageResponse.of(views, result.getNumber(), result.getSize(), result.getTotalElements());
    }

    @Transactional(readOnly = true)
    public EvidenceView findEvidence(Long sanctionId) {
        var sanction = sanctions.findById(sanctionId)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.NOT_FOUND));
        ChatEntity record = requireEvidence(sanction);
        return new EvidenceView(record.getChatId(), record.getNickname(), record.getContent(), record.getSentAt());
    }

    public ChatVisibilityEvent hide(String chatId) {
        var event = ChatVisibilityEvent.hidden(chatId);
        if (!redisHistory.hideAndPublish(event)) {
            throw new BusinessException(CommonErrorCode.NOT_FOUND, "보관 중인 채팅을 찾을 수 없습니다.");
        }
        return event;
    }

    private SanctionView toView(ChatSanctionEntity sanction) {
        ChatEntity record = requireEvidence(sanction);
        String nickname = users.findById(record.getUserId()).map(UserEntity::getNickname).orElse(record.getNickname());
        return SanctionView.from(sanction, record, nickname, LocalDateTime.now(clock));
    }

    private ChatEntity requireEvidence(ChatSanctionEntity sanction) {
        return evidence.findById(sanction.getEvidenceId())
                .orElseThrow(() -> new BusinessException(CommonErrorCode.NOT_FOUND));
    }

    public record EvidenceView(String chatId, String nickname, String content, LocalDateTime sentAt) {}

    public record SanctionView(Long id, String chatId, String nickname, SanctionType sanctionType, SanctionReason reason,
                               LocalDateTime expiresAt, LocalDateTime revokedAt, boolean revoked, boolean active,
                               LocalDateTime createdAt, Long createdBy, Long updatedBy) {

        static SanctionView from(ChatSanctionEntity sanction, ChatEntity evidence, String nickname, LocalDateTime now) {
            return new SanctionView(sanction.getId(), evidence.getChatId(), nickname,
                    sanction.getSanctionType(), sanction.getReason(), sanction.getExpiresAt(), sanction.getRevokedAt(),
                    sanction.getRevokedAt() != null, sanction.isActiveAt(now), sanction.getCreatedAt(),
                    sanction.getCreatedBy(), sanction.getUpdatedBy());
        }
    }
}
