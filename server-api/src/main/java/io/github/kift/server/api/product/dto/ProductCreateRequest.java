package io.github.kift.server.api.product.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import static io.github.kift.server.api.product.dto.ProductFieldRules.*;

public record ProductCreateRequest(

        @NotBlank(message = CODE_REQUIRED)
        @Pattern(regexp = CODE_REGEX, message = CODE_MESSAGE)
        String code,

        @NotBlank(message = NAME_REQUIRED)
        @Size(max = NAME_MAX, message = NAME_MESSAGE)
        String name,

        @NotNull(message = PRICE_REQUIRED)
        @PositiveOrZero(message = PRICE_MESSAGE)
        Integer price,

        @NotNull(message = STOCK_REQUIRED)
        @PositiveOrZero(message = STOCK_MESSAGE)
        Integer stock
) {
}
