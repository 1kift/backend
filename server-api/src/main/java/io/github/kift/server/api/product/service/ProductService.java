package io.github.kift.server.api.product.service;

import io.github.kift.common.web.exception.BusinessException;
import io.github.kift.common.web.response.PageResponse;
import io.github.kift.domain.product.entity.ProductEntity;
import io.github.kift.domain.product.repository.ProductRepository;
import io.github.kift.server.api.product.dto.ProductCreateRequest;
import io.github.kift.server.api.product.dto.ProductDetailResponse;
import io.github.kift.server.api.product.dto.ProductResponse;
import io.github.kift.server.api.product.dto.ProductSearchRequest;
import io.github.kift.server.api.product.dto.ProductUpdateRequest;
import io.github.kift.server.api.product.exception.ProductErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ProductService {

    // 목록 정렬은 최신 등록순으로 고정한다 (클라이언트가 임의 필드로 정렬하지 못하게).
    private static final Sort LATEST_FIRST = Sort.by(Sort.Direction.DESC, "id");

    private final ProductRepository productRepository;

    @Transactional
    public ProductResponse create(ProductCreateRequest request) {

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
            return ProductResponse.from(productRepository.saveAndFlush(product));
        } catch (DataIntegrityViolationException e) {
            throw new BusinessException(ProductErrorCode.DUPLICATE_PRODUCT_CODE);
        }
    }

    @Transactional(readOnly = true)
    public PageResponse<ProductDetailResponse> search(ProductSearchRequest request) {

        // 기본값과 검색어 정규화는 ProductSearchRequest 생성 시점에 끝나 있다.
        Page<ProductEntity> result = productRepository.search(
                request.keyword(),
                request.includeDeleted(),
                PageRequest.of(request.page(), request.size(), LATEST_FIRST));

        return PageResponse.of(
                result.map(ProductDetailResponse::from).getContent(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements()
        );
    }

    @Transactional(readOnly = true)
    public ProductDetailResponse get(String code, boolean includeDeleted) {

        ProductEntity product = productRepository.findByCode(code)
                .filter(p -> includeDeleted || !p.isDeleted())
                .orElseThrow(() -> new BusinessException(ProductErrorCode.PRODUCT_NOT_FOUND));

        return ProductDetailResponse.from(product);
    }

    @Transactional
    public ProductResponse update(String code, ProductUpdateRequest request) {

        ProductEntity product = findProduct(code);

        validatePrice(request.originalPrice(), request.sellPrice());

        product.update(
                request.name(),
                request.originalPrice(),
                request.sellPrice(),
                request.stock()
        );

        return ProductResponse.from(product);
    }

    @Transactional
    public void delete(String code) {
        findProduct(code).delete();
    }

    @Transactional
    public ProductResponse restore(String code) {

        ProductEntity product = productRepository.findByCode(code)
                .orElseThrow(() -> new BusinessException(ProductErrorCode.PRODUCT_NOT_FOUND));

        if (!product.isDeleted()) {
            throw new BusinessException(ProductErrorCode.PRODUCT_NOT_DELETED);
        }

        product.restore();
        return ProductResponse.from(product);
    }

    // 삭제된 상품은 없는 상품으로 취급한다.
    private ProductEntity findProduct(String code) {
        return productRepository.findByCodeAndDeletedFalse(code)
                .orElseThrow(() -> new BusinessException(ProductErrorCode.PRODUCT_NOT_FOUND));
    }

    private void validatePrice(int originalPrice, int sellPrice) {
        if (sellPrice > originalPrice) {
            throw new BusinessException(ProductErrorCode.INVALID_PRICE);
        }
    }
}
