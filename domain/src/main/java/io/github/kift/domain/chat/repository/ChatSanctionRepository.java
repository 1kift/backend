package io.github.kift.domain.chat.repository;

import io.github.kift.domain.chat.entity.ChatSanctionEntity;
import io.github.kift.domain.chat.entity.SanctionType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.time.LocalDateTime;

public interface ChatSanctionRepository extends JpaRepository<ChatSanctionEntity, Long> {

    @Query("""
            select sanction from ChatSanctionEntity sanction
            where sanction.evidenceId in (select chat.id from ChatEntity chat where chat.userId = :userId)
            order by sanction.id desc
            """)
    List<ChatSanctionEntity> findByEvidenceUserId(@Param("userId") Long userId);

    Optional<ChatSanctionEntity> findFirstByEvidenceIdAndSanctionTypeOrderByIdDesc(Long evidenceId, SanctionType type);

    boolean existsByEvidenceId(Long evidenceId);

    @Query("""
            select e.userId from ChatSanctionEntity s, ChatEntity e
            where s.id = :sanctionId and s.evidenceId = e.id
            """)
    Optional<Long> findEvidenceUserId(@Param("sanctionId") Long sanctionId);

    @Query("""
            select s from ChatSanctionEntity s, ChatEntity e
            where s.evidenceId = e.id and e.userId = :userId and s.revokedAt is null
            and (s.expiresAt is null or s.expiresAt > :now)
            """)
    List<ChatSanctionEntity> findActive(@Param("userId") Long userId, @Param("now") LocalDateTime now);

    @Query("""
            select count(s) from ChatSanctionEntity s, ChatEntity e
            where s.evidenceId = e.id and e.userId = :userId and s.sanctionType = :type
            and s.revokedAt is null and s.reason <> io.github.kift.domain.chat.entity.SanctionReason.ABUSE
            and s.createdAt >= :start and s.createdAt < :end
            """)
    long countDailyWarnings(@Param("userId") Long userId, @Param("type") SanctionType type,
                     @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Query("""
            select s from ChatSanctionEntity s, ChatEntity e
            where s.evidenceId = e.id and (:userId is null or e.userId = :userId)
            """)
    Page<ChatSanctionEntity> findHistory(@Param("userId") Long userId, Pageable pageable);

    @Query("""
            select s from ChatSanctionEntity s, ChatEntity e
            where s.evidenceId = e.id and (:userId is null or e.userId = :userId)
            and s.revokedAt is null and (s.expiresAt is null or s.expiresAt > :now)
            and not exists (
                select b.id from ChatSanctionEntity b, ChatEntity f
                where b.evidenceId = f.id and f.userId = e.userId
                and b.revokedAt is null and (b.expiresAt is null or b.expiresAt > :now)
                and ((b.sanctionType = :ban and s.sanctionType <> :ban)
                     or (b.sanctionType = s.sanctionType and b.id > s.id))
            )
            """)
    Page<ChatSanctionEntity> findActiveUsers(@Param("userId") Long userId, @Param("now") LocalDateTime now,
                                            @Param("ban") SanctionType ban, Pageable pageable);

    @Query("""
            select distinct e.userId from ChatSanctionEntity s, ChatEntity e
            where s.evidenceId = e.id and (s.revokedAt <= :cutoff or s.expiresAt <= :cutoff)
            """)
    List<Long> findRetentionCandidates(@Param("cutoff") LocalDateTime cutoff);

    @Query("""
            select s from ChatSanctionEntity s, ChatEntity e
            where s.evidenceId = e.id and e.userId = :userId
            and (s.revokedAt <= :cutoff or s.expiresAt <= :cutoff)
            """)
    List<ChatSanctionEntity> findEndedBefore(@Param("userId") Long userId, @Param("cutoff") LocalDateTime cutoff);
}
