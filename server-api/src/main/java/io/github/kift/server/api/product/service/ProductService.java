package io.github.kift.server.api.product.service;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.domain.product.entity.ProductEntity;
import io.github.kift.domain.product.repository.ProductRepository;
import io.github.kift.server.api.product.dto.ProductCreateRequest;
import io.github.kift.server.api.product.exception.ProductErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ProductService {

    private final ProductRepository productRepository;

    @Transactional
    public Long create(ProductCreateRequest request) {

        validatePrice(request.originalPrice(), request.sellPrice());

        if (productRepository.existsByCode(request.code())) {
            throw new BusinessException(ProductErrorCode.DUPLICATE_PRODUCT_CODE);
        }

        ProductEntity product = ProductEntity.create(
                request.code(),
                request.name(),
                request.originalPrice(),
                request.sellPrice(),
                request.stock()
        );

        try {
            // 중복 검사 이후 같은 코드로 동시에 등록하면 unique 제약에서 걸린다. flush 해서 여기서 잡는다.
            return productRepository.saveAndFlush(product).getId();
        } catch (DataIntegrityViolationException e) {
            throw new BusinessException(ProductErrorCode.DUPLICATE_PRODUCT_CODE);
        }
    }

    private void validatePrice(int originalPrice, int sellPrice) {
        if (sellPrice > originalPrice) {
            throw new BusinessException(ProductErrorCode.INVALID_PRICE);
        }
    }
}
