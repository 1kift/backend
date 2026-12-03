package io.github.kift.server.api.event.service;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.domain.product.entity.ProductEntity;
import io.github.kift.domain.product.repository.ProductRepository;
import io.github.kift.server.api.event.dto.EventCreateRequest;
import io.github.kift.server.api.event.dto.EventResponse;
import io.github.kift.server.api.event.exception.EventErrorCode;
import io.github.kift.server.api.product.exception.ProductErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 이벤트 재고는 상품 재고에서 떼어 배정한다 (할당 모델).
 * 이벤트를 만들면 그만큼 상품 재고가 줄고, 주문은 이벤트 재고(remainingStock)만 줄인다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class EventService {

    private final EventRepository eventRepository;
    private final ProductRepository productRepository;

    @Transactional
    public EventResponse create(EventCreateRequest request) {
        validatePeriod(request.openAt(), request.closeAt());

        // 같은 상품으로 동시에 이벤트를 만들 때 재고가 음수가 되지 않도록 상품 row 에 락을 건다.
        ProductEntity product = productRepository.findForUpdateByCodeAndDeletedFalse(request.productCode())
                .orElseThrow(() -> new BusinessException(ProductErrorCode.PRODUCT_NOT_FOUND));

        if (request.stock() > product.getStock()) {
            throw new BusinessException(EventErrorCode.INSUFFICIENT_PRODUCT_STOCK);
        }

        product.decreaseStock(request.stock());

        EventEntity event = EventEntity.create(
                product.getId(),
                request.price(),
                request.stock(),
                request.openAt(),
                request.closeAt()
        );

        return EventResponse.from(eventRepository.save(event), product);
    }

    private void validatePeriod(LocalDateTime openAt, LocalDateTime closeAt) {
        if (!openAt.isBefore(closeAt)) {
            throw new BusinessException(EventErrorCode.INVALID_EVENT_PERIOD);
        }
    }
}
