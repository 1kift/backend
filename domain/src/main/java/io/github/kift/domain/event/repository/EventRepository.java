package io.github.kift.domain.event.repository;

import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.entity.EventStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Optional;

public interface EventRepository extends JpaRepository<EventEntity, Long> {

    Optional<EventEntity> findByEventId(String eventId);

    // 지금 진행 중인 이벤트 (openAt <= now < closeAt) 중 가장 먼저 시작한 것
    Optional<EventEntity> findFirstByStatusAndOpenAtLessThanEqualAndCloseAtAfterOrderByOpenAtAsc(
            EventStatus status, LocalDateTime openAtBound, LocalDateTime closeAtBound);

    // 아직 시작 전인 이벤트 (now < openAt) 중 가장 빨리 시작하는 것
    Optional<EventEntity> findFirstByStatusAndOpenAtAfterOrderByOpenAtAsc(EventStatus status, LocalDateTime now);

    // 이벤트 수정/삭제 시 같은 이벤트를 동시에 바꾸지 못하게 row 락을 건다.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT e FROM EventEntity e WHERE e.eventId = :eventId")
    Optional<EventEntity> findForUpdateByEventId(@Param("eventId") String eventId);
}
