package io.github.kift.domain.product.entity;

import io.github.kift.domain.common.BaseEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "product")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Getter
public class ProductEntity extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true, columnDefinition = "VARCHAR(20)", nullable = false)
    private String code;

    @Column(columnDefinition = "VARCHAR(20)", nullable = false)
    private String name;

    @Column(nullable = false)
    private int originalPrice;

    @Column(nullable = false)
    private int sellPrice;

    @Column(nullable = false)
    private int stock;

    // 소프트 삭제: 주문(OrderEntity.productId)이 상품을 참조하므로 row 를 지우지 않는다.
    @Column(nullable = false)
    private boolean deleted;

    public static ProductEntity create(String code, String name, int originalPrice, int sellPrice, int stock) {
        ProductEntity product = new ProductEntity();
        product.code = code;
        product.name = name;
        product.originalPrice = originalPrice;
        product.sellPrice = sellPrice;
        product.stock = stock;
        return product;
    }

    // 상품 코드는 식별용이라 수정하지 않는다.
    public void update(String name, int originalPrice, int sellPrice, int stock) {
        this.name = name;
        this.originalPrice = originalPrice;
        this.sellPrice = sellPrice;
        this.stock = stock;
    }

    public void delete() {
        this.deleted = true;
    }

    public void restore() {
        this.deleted = false;
    }
}
