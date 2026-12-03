package io.github.kift.server.api.product.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import static io.github.kift.server.api.product.dto.ProductFieldRules.*;

/**
 * 상품 코드는 수정 대상이 아니므로 받지 않는다.
 */
public record ProductUpdateRequest(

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
