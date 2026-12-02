package io.github.kift.server.api.order.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record CreateOrderRequest(
        @NotNull @Positive Long eventId,
        @NotNull @Positive Long productId
) {}
