package io.github.kift.domain.event.repository;

import io.github.kift.domain.event.entity.EventEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface EventRepository extends JpaRepository<EventEntity, Long> {

    Optional<EventEntity> findByEventId(String eventId);

    // 이벤트 수정/삭제 시 같은 이벤트를 동시에 바꾸지 못하게 row 락을 건다.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT e FROM EventEntity e WHERE e.eventId = :eventId")
    Optional<EventEntity> findForUpdateByEventId(@Param("eventId") String eventId);
}
