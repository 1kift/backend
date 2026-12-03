package io.github.kift.server.api.event.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

import java.time.LocalDateTime;

import static io.github.kift.server.api.event.dto.EventFieldRules.*;
import static io.github.kift.server.api.product.dto.ProductFieldRules.CODE_MESSAGE;
import static io.github.kift.server.api.product.dto.ProductFieldRules.CODE_REGEX;

/**
 * 이벤트 수정 요청. 시작 전 이벤트만 수정할 수 있고, 상품도 바꿀 수 있다.
 */
public record EventUpdateRequest(

        @NotBlank(message = PRODUCT_CODE_REQUIRED)
        @Pattern(regexp = CODE_REGEX, message = CODE_MESSAGE)
        String productCode,

        @NotNull(message = PRICE_REQUIRED)
        @PositiveOrZero(message = PRICE_MESSAGE)
        Integer price,

        @NotNull(message = STOCK_REQUIRED)
        @Positive(message = STOCK_MESSAGE)
        Integer stock,

        @NotNull(message = OPEN_AT_REQUIRED)
        LocalDateTime openAt,

        @NotNull(message = CLOSE_AT_REQUIRED)
        LocalDateTime closeAt
) {
}
