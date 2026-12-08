package io.github.kift.server.api.orders.application.port.in;

public interface CreateOrderUseCase {
    String create(Long userId, Long eventId, Long productId);
}
