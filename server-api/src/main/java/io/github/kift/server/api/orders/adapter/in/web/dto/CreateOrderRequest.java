package io.github.kift.server.api.orders.adapter.in.web.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record CreateOrderRequest(
        @NotNull @Positive Long eventId,
        @NotNull @Positive Long productId
) {}
