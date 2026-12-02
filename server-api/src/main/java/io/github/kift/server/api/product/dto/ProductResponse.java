package io.github.kift.server.api.product.dto;

import io.github.kift.domain.product.entity.ProductEntity;

/**
 * 상품 응답. 내부 PK(id)는 노출하지 않고 상품 코드(code)를 외부 식별자로 쓴다.
 */
public record ProductResponse(
        String code,
        String name,
        int originalPrice,
        int sellPrice,
        int stock
) {

    public static ProductResponse from(ProductEntity product) {
        return new ProductResponse(
                product.getCode(),
                product.getName(),
                product.getOriginalPrice(),
                product.getSellPrice(),
                product.getStock()
        );
    }
}
