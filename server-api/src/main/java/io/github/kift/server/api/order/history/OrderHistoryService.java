package io.github.kift.server.api.order.history;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.common.web.response.PageResponse;
import io.github.kift.domain.event.entity.EventEntity;
import io.github.kift.domain.event.repository.EventRepository;
import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.domain.payment.entity.PaymentEntity;
import io.github.kift.domain.payment.repository.PaymentRepository;
import io.github.kift.domain.product.entity.ProductEntity;
import io.github.kift.domain.product.repository.ProductRepository;
import io.github.kift.server.api.order.dto.OrderDetailResponse;
import io.github.kift.server.api.order.dto.OrderSearchRequest;
import io.github.kift.server.api.order.dto.OrderSummaryResponse;
import io.github.kift.server.api.order.exception.OrderErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 마이페이지 주문 내역 조회. 표시 상태 판정은 OrderHistoryView 에 맡긴다.
 * 결제·이벤트·상품은 페이지 단위로 IN 조회해서, 쿼리 수가 페이지 크기와 관계없이 고정된다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class OrderHistoryService {

    private static final Sort LATEST_FIRST = Sort.by(Sort.Direction.DESC, "createdAt")
            .and(Sort.by(Sort.Direction.DESC, "id"));

    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;
    private final EventRepository eventRepository;
    private final ProductRepository productRepository;

    public PageResponse<OrderSummaryResponse> getOrders(Long userId, OrderSearchRequest request) {
        Page<OrderEntity> result = orderRepository.findByUserId(
                userId, PageRequest.of(request.page(), request.size(), LATEST_FIRST));
        List<OrderEntity> orders = result.getContent();

        Map<Long, List<PaymentEntity>> paymentsByOrderId = paymentsByOrderId(orders);
        Map<Long, String> productNameByEventId = productNameByEventId(orders);
        LocalDateTime now = LocalDateTime.now();

        List<OrderSummaryResponse> content = orders.stream()
                .map(order -> OrderSummaryResponse.of(
                        order,
                        productNameByEventId.get(order.getEventId()),
                        OrderHistoryView.of(order, paymentsByOrderId.getOrDefault(order.getId(), List.of()), now)))
                .toList();

        return PageResponse.of(content, result.getNumber(), result.getSize(), result.getTotalElements());
    }

    // 남의 주문이나 없는 주문은 구분하지 않고 404 (남의 주문이 있는지 알려 주지 않는다).
    public OrderDetailResponse getOrder(Long userId, String orderNo) {
        OrderEntity order = orderRepository.findByOrderNoAndUserId(orderNo, userId)
                .orElseThrow(() -> new BusinessException(OrderErrorCode.ORDER_NOT_FOUND));

        // 이벤트나 상품을 찾지 못해도 주문 상세는 보여 준다 (eventId·상품명 null).
        EventEntity event = eventRepository.findById(order.getEventId()).orElse(null);
        String productName = event == null ? null : productRepository.findById(event.getProductId())
                .map(ProductEntity::getName)
                .orElse(null);
        if (productName == null) {
            log.warn("주문 상세: 상품명을 찾지 못함 orderNo={}, eventId={}", orderNo, order.getEventId());
        }

        OrderHistoryView view = OrderHistoryView.of(
                order, paymentRepository.findAllByOrderId(order.getId()), LocalDateTime.now());

        return OrderDetailResponse.of(order, event == null ? null : event.getEventId(), productName, view);
    }

    private Map<Long, List<PaymentEntity>> paymentsByOrderId(List<OrderEntity> orders) {
        if (orders.isEmpty()) {
            return Map.of();
        }
        List<Long> orderIds = orders.stream().map(OrderEntity::getId).toList();
        return paymentRepository.findAllByOrderIdIn(orderIds).stream()
                .collect(Collectors.groupingBy(PaymentEntity::getOrderId));
    }

    // eventId(내부 Long) → 상품명. 삭제된 상품도 이름은 보여 준다.
    // 이벤트나 상품을 찾지 못한 주문은 맵에 없다 (상품명 null). 목록 전체를 실패시키지 않는다.
    private Map<Long, String> productNameByEventId(List<OrderEntity> orders) {
        Set<Long> eventIds = orders.stream().map(OrderEntity::getEventId).collect(Collectors.toSet());
        if (eventIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, EventEntity> eventById = eventRepository.findAllById(eventIds).stream()
                .collect(Collectors.toMap(EventEntity::getId, Function.identity()));

        Set<Long> productIds = eventById.values().stream().map(EventEntity::getProductId).collect(Collectors.toSet());
        Map<Long, String> productNameById = productRepository.findAllById(productIds).stream()
                .collect(Collectors.toMap(ProductEntity::getId, ProductEntity::getName));

        Map<Long, String> result = new HashMap<>();
        for (Long eventId : eventIds) {
            EventEntity event = eventById.get(eventId);
            String productName = event == null ? null : productNameById.get(event.getProductId());
            if (productName == null) {
                log.warn("주문 내역: 상품명을 찾지 못함 eventId={}", eventId);
                continue;
            }
            result.put(eventId, productName);
        }
        return result;
    }
}
