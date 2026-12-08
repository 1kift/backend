package io.github.kift.server.api.orders.application;

import io.github.kift.domain.order.entity.OrderEntity;
import io.github.kift.domain.order.repository.OrderRepository;
import io.github.kift.server.api.orders.application.port.in.CreateOrderUseCase;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class OrderService implements CreateOrderUseCase {

    private final OrderRepository orderRepository;

    //시간이 되었을때 버튼을 누르면 실행
    @Override
    @Transactional
    public String create(Long userId, Long eventId, Long productId) {
        String orderNo = UUID.randomUUID().toString();
        LocalDateTime expiredAt = LocalDateTime.now().plusMinutes(1); //1분 뒤 만료

        OrderEntity order = OrderEntity.pending(
                orderNo, userId, eventId, productId, 1, 1_000, expiredAt
        );

        orderRepository.save(order);
        return orderNo;
    }

}
