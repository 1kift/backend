package io.github.kift.server.api.product.controller;

import io.github.kift.common.web.response.ApiResponse;
import io.github.kift.server.api.product.dto.ProductCreateRequest;
import io.github.kift.server.api.product.dto.ProductUpdateRequest;
import io.github.kift.server.api.product.service.ProductService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/**
 * 상품 등록/수정/삭제는 ADMIN 만 호출할 수 있다 (SecurityConfig 참고).
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/products")
public class ProductController {

    private final ProductService productService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Long> create(@RequestBody @Valid ProductCreateRequest request) {
        return ApiResponse.ok(productService.create(request), "상품이 등록되었습니다.");
    }

    @PutMapping("/{id}")
    @ResponseStatus(HttpStatus.OK)
    public ApiResponse<Long> update(@PathVariable Long id, @RequestBody @Valid ProductUpdateRequest request) {
        return ApiResponse.ok(productService.update(id, request), "상품이 수정되었습니다.");
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.OK)
    public ApiResponse<Void> delete(@PathVariable Long id) {
        productService.delete(id);
        return ApiResponse.ok(null, "상품이 삭제되었습니다.");
    }
}
