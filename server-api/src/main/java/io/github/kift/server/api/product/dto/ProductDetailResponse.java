package io.github.kift.server.api.product.dto;

import io.github.kift.domain.product.entity.ProductEntity;

import java.time.LocalDateTime;

/**
 * 관리자 조회용 상품 응답. 등록/수정 응답(ProductResponse)에 삭제 여부와 등록/수정 일시를 더한다.
 * 내부 PK(id)는 노출하지 않는다.
 */
public record ProductDetailResponse(
        String code,
        String name,
        int originalPrice,
        int sellPrice,
        int stock,
        boolean deleted,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {

    public static ProductDetailResponse from(ProductEntity product) {
        return new ProductDetailResponse(
                product.getCode(),
                product.getName(),
                product.getOriginalPrice(),
                product.getSellPrice(),
                product.getStock(),
                product.isDeleted(),
                product.getCreatedAt(),
                product.getUpdatedAt()
        );
    }
}
