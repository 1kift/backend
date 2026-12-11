package io.github.kift.server.api.event.service;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.common.web.response.PageResponse;
import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.entity.EventStatus;
import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.domain.order.entity.OrderStatus;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.domain.product.entity.ProductEntity;
import io.github.kift.domain.product.repository.ProductRepository;
import io.github.kift.domain.user.entity.UserEntity;
import io.github.kift.domain.user.repository.UserRepository;
import io.github.kift.server.api.event.dto.EventCreateRequest;
import io.github.kift.server.api.event.dto.EventResponse;
import io.github.kift.server.api.event.dto.EventResultResponse;
import io.github.kift.server.api.event.dto.EventSearchRequest;
import io.github.kift.server.api.event.dto.EventSummaryResponse;
import io.github.kift.server.api.event.dto.EventUpdateRequest;
import io.github.kift.server.api.event.dto.EventWinnerResponse;
import io.github.kift.server.api.event.exception.EventErrorCode;
import io.github.kift.server.api.product.exception.ProductErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 이벤트 재고는 상품 재고에서 떼어 배정한다 (할당 모델).
 * 이벤트를 만들면 그만큼 상품 재고가 줄고, 주문은 이벤트 재고(remainingStock)만 줄인다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class EventService {

    // 시작 시각이 같으면 먼저 등록한 이벤트가 앞에 오도록 id 로 한 번 더 정렬한다.
    private static final Sort OPEN_AT_ASC = Sort.by(Sort.Direction.ASC, "openAt")
            .and(Sort.by(Sort.Direction.ASC, "id"));

    private final EventRepository eventRepository;
    private final ProductRepository productRepository;
    private final OrderRepository orderRepository;
    private final UserRepository userRepository;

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

    /**
     * 시작 전 이벤트만 수정할 수 있다.
     * 이벤트에 배정했던 재고를 기존 상품에 돌려주고, 새 재고를 (같거나 바뀐) 상품에서 다시 뺀다.
     * 락 순서: 이벤트 -> 상품(id 오름차순). 순서를 고정해 데드락을 막는다.
     */
    @Transactional
    public EventResponse update(String eventId, EventUpdateRequest request) {
        EventEntity event = eventRepository.findForUpdateByEventId(eventId)
                .orElseThrow(() -> new BusinessException(EventErrorCode.EVENT_NOT_FOUND));

        if (event.isStarted(LocalDateTime.now())) {
            throw new BusinessException(EventErrorCode.EVENT_ALREADY_STARTED);
        }

        validatePeriod(request.openAt(), request.closeAt());

        Long newProductId = productRepository.findIdByCodeAndDeletedFalse(request.productCode())
                .orElseThrow(() -> new BusinessException(ProductErrorCode.PRODUCT_NOT_FOUND));
        Long oldProductId = event.getProductId();

        ProductEntity newProduct;
        if (newProductId.equals(oldProductId)) {
            newProduct = lockProduct(newProductId);

            // 기존에 배정했던 재고를 돌려받았다고 보고 검사한다.
            if (request.stock() > newProduct.getStock() + event.getTotalStock()) {
                throw new BusinessException(EventErrorCode.INSUFFICIENT_PRODUCT_STOCK);
            }
            newProduct.increaseStock(event.getTotalStock());
        } else {
            ProductEntity oldProduct;
            if (oldProductId < newProductId) {
                oldProduct = lockProduct(oldProductId);
                newProduct = lockProduct(newProductId);
            } else {
                newProduct = lockProduct(newProductId);
                oldProduct = lockProduct(oldProductId);
            }

            // id 조회와 락 사이에 삭제됐을 수 있다.
            if (newProduct.isDeleted()) {
                throw new BusinessException(ProductErrorCode.PRODUCT_NOT_FOUND);
            }
            if (request.stock() > newProduct.getStock()) {
                throw new BusinessException(EventErrorCode.INSUFFICIENT_PRODUCT_STOCK);
            }
            oldProduct.increaseStock(event.getTotalStock());
        }

        newProduct.decreaseStock(request.stock());

        event.update(
                newProduct.getId(),
                request.price(),
                request.stock(),
                request.openAt(),
                request.closeAt()
        );

        return EventResponse.from(event, newProduct);
    }

    /**
     * 시작 전 이벤트만 삭제할 수 있다. 배정했던 재고를 상품에 돌려주고 이벤트 row 를 지운다.
     * 시작 전에는 주문이 생길 수 없으므로 주문이 참조할 일이 없어 소프트 삭제하지 않는다.
     * 상품이 삭제(소프트 삭제)된 상태여도 재고는 돌려준다.
     */
    @Transactional
    public void delete(String eventId) {
        EventEntity event = eventRepository.findForUpdateByEventId(eventId)
                .orElseThrow(() -> new BusinessException(EventErrorCode.EVENT_NOT_FOUND));

        if (event.isStarted(LocalDateTime.now())) {
            throw new BusinessException(EventErrorCode.EVENT_ALREADY_STARTED);
        }

        lockProduct(event.getProductId())
                .increaseStock(event.getRemainingStock());

        eventRepository.delete(event);
    }

    // 메인/관리자 공용 목록 (비로그인 허용). 종료된 이벤트도 포함하고, 시작 시각이 빠른 순으로 정렬한다.
    // 상품 정보와 수량은 노출하지 않는다.
    public PageResponse<EventSummaryResponse> search(EventSearchRequest request) {
        Page<EventEntity> result = eventRepository.findAll(
                PageRequest.of(request.page(), request.size(), OPEN_AT_ASC));

        return PageResponse.of(
                result.map(EventSummaryResponse::from).getContent(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements()
        );
    }

    // 관리자 전용 단건 조회
    public EventResponse get(String eventId) {
        EventEntity event = eventRepository.findByEventId(eventId)
                .orElseThrow(() -> new BusinessException(EventErrorCode.EVENT_NOT_FOUND));

        return EventResponse.from(event, findProduct(event.getProductId()));
    }

    /**
     * 로그인한 회원용 이벤트 결과. 당첨자는 결제까지 끝낸(PAID) 주문의 회원이고, 선착순(주문 생성 순)으로 정렬한다.
     * 결제 대기(PENDING) 주문은 만료될 수 있어서 넣지 않는다.
     */
    public EventResultResponse getResult(String eventId, Long userId) {
        EventEntity event = eventRepository.findByEventId(eventId)
                .orElseThrow(() -> new BusinessException(EventErrorCode.EVENT_NOT_FOUND));
        ProductEntity product = findProduct(event.getProductId());

        List<OrderEntity> paidOrders =
                orderRepository.findByEventIdAndStatusOrderByCreatedAtAscIdAsc(event.getId(), OrderStatus.PAID);

        // 탈퇴(soft delete)해도 닉네임은 남아 있으므로 그대로 보여 준다.
        Set<Long> winnerIds = paidOrders.stream().map(OrderEntity::getUserId).collect(Collectors.toSet());
        Map<Long, String> nicknameById = userRepository.findAllById(winnerIds).stream()
                .collect(Collectors.toMap(UserEntity::getId, UserEntity::getNickname));

        List<EventWinnerResponse> winners = new ArrayList<>();
        for (OrderEntity order : paidOrders) {
            String nickname = nicknameById.get(order.getUserId());
            if (nickname == null) {
                log.warn("이벤트 결과: 당첨자 회원을 찾지 못해 제외 eventId={}, orderNo={}", eventId, order.getOrderNo());
                continue;
            }
            winners.add(new EventWinnerResponse(nickname, order.getCreatedAt(), order.getUserId().equals(userId)));
        }

        return EventResultResponse.of(event, product, winners);
    }

    /**
     * 메인 페이지에 보여줄 이벤트 1건.
     * 진행 중인 이벤트가 있으면 그것을, 없으면 시작 전 이벤트 중 가장 빨리 시작하는 것을 돌려준다.
     * 둘 다 없으면 null. 비로그인 허용이라 상품 정보와 수량은 노출하지 않는다.
     */
    public EventSummaryResponse getUpcoming() {
        LocalDateTime now = LocalDateTime.now();

        return eventRepository
                .findFirstByStatusAndOpenAtLessThanEqualAndCloseAtAfterOrderByOpenAtAsc(EventStatus.OPEN, now, now)
                .or(() -> eventRepository.findFirstByStatusAndOpenAtAfterOrderByOpenAtAsc(EventStatus.OPEN, now))
                .map(EventSummaryResponse::from)
                .orElse(null);
    }

    // 이벤트가 참조하는 상품은 소프트 삭제만 되므로 항상 있어야 한다.
    private ProductEntity findProduct(Long productId) {
        return productRepository.findById(productId)
                .orElseThrow(() -> new BusinessException(ProductErrorCode.PRODUCT_NOT_FOUND));
    }

    private ProductEntity lockProduct(Long productId) {
        return productRepository.findForUpdateById(productId)
                .orElseThrow(() -> new BusinessException(ProductErrorCode.PRODUCT_NOT_FOUND));
    }

    private void validatePeriod(LocalDateTime openAt, LocalDateTime closeAt) {
        if (!openAt.isBefore(closeAt)) {
            throw new BusinessException(EventErrorCode.INVALID_EVENT_PERIOD);
        }
    }
}
