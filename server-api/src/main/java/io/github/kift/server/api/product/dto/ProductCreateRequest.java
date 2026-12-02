package io.github.kift.server.api.product.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

public record ProductCreateRequest(

        @NotBlank(message = "상품 코드는 필수입니다.")
        @Size(max = 20, message = "상품 코드는 20자 이하여야 합니다.")
        String code,

        @NotBlank(message = "상품명은 필수입니다.")
        @Size(max = 20, message = "상품명은 20자 이하여야 합니다.")
        String name,

        @NotNull(message = "정가는 필수입니다.")
        @PositiveOrZero(message = "정가는 0 이상이어야 합니다.")
        Integer originalPrice,

        @NotNull(message = "판매가는 필수입니다.")
        @PositiveOrZero(message = "판매가는 0 이상이어야 합니다.")
        Integer sellPrice,

        @NotNull(message = "재고는 필수입니다.")
        @PositiveOrZero(message = "재고는 0 이상이어야 합니다.")
        Integer stock
) {
}
