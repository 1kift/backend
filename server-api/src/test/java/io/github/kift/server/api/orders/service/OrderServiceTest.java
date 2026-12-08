package io.github.kift.server.api.orders.service;

import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.domain.order.entity.OrderStatus;
import io.github.kift.domain.order.repository.OrderRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
public class OrderServiceTest {

    @Autowired OrderRepository orderRepository;
    @Autowired OrderService orderService;

    @Test
    void 주문을_생성하면_1분간_유효한_쿠폰_한_장의_주문을_저장한다() {
        LocalDateTime earliestExpiry = LocalDateTime.now().plusMinutes(1);
        String orderNo = orderService.create(1L, 20L,30L);
        LocalDateTime latestExpiry = LocalDateTime.now().plusMinutes(1);

        OrderEntity order = orderRepository.findLockedByOrderNoAndUserId(orderNo, 1L).orElseThrow();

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
