package io.github.kift.server.api.product.service;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.domain.product.entity.ProductEntity;
import io.github.kift.domain.product.repository.ProductRepository;
import io.github.kift.server.api.product.dto.ProductCreateRequest;
import io.github.kift.server.api.product.dto.ProductUpdateRequest;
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

    @Transactional
    public Long update(Long id, ProductUpdateRequest request) {

        ProductEntity product = findProduct(id);

        validatePrice(request.originalPrice(), request.sellPrice());

        // 영속 상태의 엔티티라 변경 감지(dirty checking)로 커밋 시점에 반영된다.
        product.update(
                request.name(),
                request.originalPrice(),
                request.sellPrice(),
                request.stock()
        );

        return product.getId();
    }

    @Transactional
    public void delete(Long id) {
        findProduct(id).delete();
    }

    // 삭제된 상품은 없는 상품으로 취급한다.
    private ProductEntity findProduct(Long id) {
        return productRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new BusinessException(ProductErrorCode.PRODUCT_NOT_FOUND));
    }

    private void validatePrice(int originalPrice, int sellPrice) {
        if (sellPrice > originalPrice) {
            throw new BusinessException(ProductErrorCode.INVALID_PRICE);
        }
    }
}
