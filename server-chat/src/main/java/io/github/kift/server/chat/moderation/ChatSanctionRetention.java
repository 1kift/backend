package io.github.kift.server.chat.moderation;

import io.github.kift.domain.chat.repository.ChatSanctionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;

@Slf4j
@Component
@RequiredArgsConstructor
public class ChatSanctionRetention {

    private final ChatSanctionRepository sanctions;
    private final ChatSanctionService service;
    private final Clock clock;

    @Scheduled(cron = "0 0 * * * *", zone = "Asia/Seoul")
    public void purge() {
        LocalDateTime cutoff = LocalDateTime.now(clock).minusDays(30);
        for (Long userId : sanctions.findRetentionCandidates(cutoff)) {
            try {
                service.purgeEnded(userId, cutoff);
            } catch (RuntimeException e) {
                log.warn("채팅 제재 보관 기간 정리 실패: 회원 ID {}", userId, e);
            }
        }
    }
}
