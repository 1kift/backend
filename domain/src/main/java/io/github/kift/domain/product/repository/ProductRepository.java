package io.github.kift.domain.product.repository;

import io.github.kift.domain.product.entity.ProductEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProductRepository extends JpaRepository<ProductEntity, Long> {

    boolean existsByCode(String code);
}
