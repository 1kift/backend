package io.github.kift.domain.chat.repository;

import io.github.kift.domain.chat.entity.ChatSanctionEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface ChatSanctionRepository extends JpaRepository<ChatSanctionEntity, Long> {

    @Query("""
            select sanction from ChatSanctionEntity sanction
            where sanction.evidenceId in (select chat.id from ChatEntity chat where chat.userId = :userId)
            order by sanction.id desc
            """)
    List<ChatSanctionEntity> findByEvidenceUserId(@Param("userId") Long userId);
}
