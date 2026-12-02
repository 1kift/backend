package io.github.kift.domain.product.repository;

import io.github.kift.domain.product.entity.ProductEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ProductRepository extends JpaRepository<ProductEntity, Long> {

    // 삭제된 상품도 포함해서 검사한다: code 는 unique 제약이라 삭제된 상품의 코드도 재사용할 수 없다.
    boolean existsByCode(String code);

    Optional<ProductEntity> findByCodeAndDeletedFalse(String code);
}
