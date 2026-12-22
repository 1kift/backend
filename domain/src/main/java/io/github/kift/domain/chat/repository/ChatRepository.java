package io.github.kift.domain.chat.repository;

import io.github.kift.domain.chat.entity.ChatEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ChatRepository extends JpaRepository<ChatEntity, Long> {
    Optional<ChatEntity> findByChatId(String chatId);
}
