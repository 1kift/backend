package io.github.kift.server.api.orders.service;

import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.domain.order.entity.OrderStatus;
import io.github.kift.domain.order.repository.OrderRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

public class OrderServiceTest {

    @Test
    void 주문을_생성하면_1분간_유효한_쿠폰_한_장의_주문을_저장한다() {
        OrderRepository orderRepository = mock(OrderRepository.class);
//        OrderRepository orderRepository = new OrderRepository();
        OrderService orderService = new OrderService(orderRepository);

        LocalDateTime earliestExpiry = LocalDateTime.now().plusMinutes(1);
        String orderNo = orderService.create(1L, 20L,30L);
        LocalDateTime latestExpiry = LocalDateTime.now().plusMinutes(1);

        ArgumentCaptor<OrderEntity> captor = ArgumentCaptor.forClass(OrderEntity.class);
        verify(orderRepository).save(captor.capture());
        OrderEntity order = captor.getValue();

        assertThat(orderNo).isNotBlank().isEqualTo(order.getOrderNo());
        assertThat(order.getUserId()).isEqualTo(1L);
        assertThat(order.getEventId()).isEqualTo(20L);
        assertThat(order.getProductId()).isEqualTo(30L);
        assertThat(order.getQuantity()).isEqualTo(1);
        assertThat(order.getTotalPrice()).isEqualTo(1_000);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(order.getExpiredAt()).isBetween(earliestExpiry, latestExpiry);

    }
}
