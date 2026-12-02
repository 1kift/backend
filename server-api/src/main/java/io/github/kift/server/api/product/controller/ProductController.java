package io.github.kift.server.api.product.controller;

import io.github.kift.common.web.response.ApiResponse;
import io.github.kift.common.web.response.PageResponse;
import io.github.kift.server.api.product.dto.ProductCreateRequest;
import io.github.kift.server.api.product.dto.ProductDetailResponse;
import io.github.kift.server.api.product.dto.ProductResponse;
import io.github.kift.server.api.product.dto.ProductSearchRequest;
import io.github.kift.server.api.product.dto.ProductUpdateRequest;
import io.github.kift.server.api.product.service.ProductService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import static io.github.kift.server.api.product.dto.ProductFieldRules.*;

/**
 * 상품 관리 API 전체(조회 포함)는 ADMIN 만 호출할 수 있다 (SecurityConfig 참고).
 * 사용자에게는 상품이 직접 노출되지 않고 이벤트를 통해 노출된다.
 * 외부 식별자는 내부 PK(id)가 아니라 상품 코드(code)다.
 *
 * 경로 변수/쿼리 파라미터 검증은 Spring MVC 내장 메서드 검증으로 동작한다 (클래스에 @Validated 를 붙이지 않는다).
 * 실패하면 HandlerMethodValidationException -> GlobalExceptionHandler 에서 400.
 * 목록 조회 조건(@Valid @ModelAttribute ProductSearchRequest) 검증 실패는 MethodArgumentNotValidException -> 400.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/products")
public class ProductController {

    private final ProductService productService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ProductResponse> create(@RequestBody @Valid ProductCreateRequest request) {
        return ApiResponse.ok(productService.create(request), "상품이 등록되었습니다.");
    }

    @GetMapping
    @ResponseStatus(HttpStatus.OK)
    public ApiResponse<PageResponse<ProductDetailResponse>> search(@Valid @ModelAttribute ProductSearchRequest request) {
        return ApiResponse.ok(productService.search(request), "상품 목록이 조회되었습니다.");
    }

    @GetMapping("/{code}")
    @ResponseStatus(HttpStatus.OK)
    public ApiResponse<ProductDetailResponse> get(
            @PathVariable @Pattern(regexp = CODE_REGEX, message = CODE_MESSAGE) String code,
            @RequestParam(defaultValue = "false") boolean includeDeleted) {
        return ApiResponse.ok(productService.get(code, includeDeleted), "상품이 조회되었습니다.");
    }

    @PutMapping("/{code}")
    @ResponseStatus(HttpStatus.OK)
    public ApiResponse<ProductResponse> update(
            @PathVariable @Pattern(regexp = CODE_REGEX, message = CODE_MESSAGE) String code,
            @RequestBody @Valid ProductUpdateRequest request) {
        return ApiResponse.ok(productService.update(code, request), "상품이 수정되었습니다.");
    }

    @DeleteMapping("/{code}")
    @ResponseStatus(HttpStatus.OK)
    public ApiResponse<Void> delete(@PathVariable @Pattern(regexp = CODE_REGEX, message = CODE_MESSAGE) String code) {
        productService.delete(code);
        return ApiResponse.ok(null, "상품이 삭제되었습니다.");
    }

    @PostMapping("/{code}/restore")
    @ResponseStatus(HttpStatus.OK)
    public ApiResponse<ProductResponse> restore(@PathVariable @Pattern(regexp = CODE_REGEX, message = CODE_MESSAGE) String code) {
        return ApiResponse.ok(productService.restore(code), "상품이 복구되었습니다.");
    }
}
