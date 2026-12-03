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
    private int price;

    @Column(nullable = false)
    private int stock;

    @Column(nullable = false)
    private boolean deleted;

    public static ProductEntity create(String code, String name, int price, int stock) {
        ProductEntity product = new ProductEntity();
        product.code = code;
        product.name = name;
        product.price = price;
        product.stock = stock;
        return product;
    }

    public void update(String name, int price, int stock) {
        this.name = name;
        this.price = price;
        this.stock = stock;
    }

    // 이벤트에 재고를 배정할 때 쓴다. 재고가 충분한지는 호출하는 쪽에서 검사한다.
    public void decreaseStock(int quantity) {
        this.stock -= quantity;
    }

    // 이벤트 수정/삭제로 배정했던 재고를 돌려받을 때 쓴다.
    public void increaseStock(int quantity) {
        this.stock += quantity;
    }

    public void delete() {
        this.deleted = true;
    }

    public void restore() {
        this.deleted = false;
    }
}
