package io.github.kift.server.api.order.dto;

import jakarta.validation.constraints.NotBlank;

import static io.github.kift.server.api.order.dto.OrderFieldRules.EVENT_ID_REQUIRED;

public record OrderCreateRequest(

        @NotBlank(message = EVENT_ID_REQUIRED)
        String eventId
) {
}
