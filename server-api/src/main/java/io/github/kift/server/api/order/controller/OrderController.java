package io.github.kift.server.api.order.controller;

import io.github.kift.common.web.response.ApiResponse;
import io.github.kift.common.web.response.PageResponse;
import io.github.kift.server.api.auth.userdetails.CustomUserDetails;
import io.github.kift.server.api.order.dto.OrderCreateRequest;
import io.github.kift.server.api.order.dto.OrderCreateResponse;
import io.github.kift.server.api.order.dto.OrderDetailResponse;
import io.github.kift.server.api.order.dto.OrderSearchRequest;
import io.github.kift.server.api.order.dto.OrderSummaryResponse;
import io.github.kift.server.api.order.history.OrderHistoryService;
import io.github.kift.server.api.order.service.OrderCreator;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/orders")
@RequiredArgsConstructor
public class OrderController {

    private final OrderCreator orderCreator;
    private final OrderHistoryService orderHistoryService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<OrderCreateResponse> create(
            @Valid @RequestBody OrderCreateRequest request,
            @AuthenticationPrincipal CustomUserDetails principal
    ) {
        Long userId = principal.getUser().getId();
        return ApiResponse.ok(orderCreator.create(userId, request.eventId()), "주문이 생성되었습니다.");
    }

    // 마이페이지 주문 내역 목록 (최신순)
    @GetMapping
    public ApiResponse<PageResponse<OrderSummaryResponse>> getOrders(
            @Valid @ModelAttribute OrderSearchRequest request,
            @AuthenticationPrincipal CustomUserDetails principal
    ) {
        Long userId = principal.getUser().getId();
        return ApiResponse.ok(orderHistoryService.getOrders(userId, request), "주문 목록 조회 성공");
    }

    // 마이페이지 주문 상세
    @GetMapping("/{orderNo}")
    public ApiResponse<OrderDetailResponse> getOrder(
            @PathVariable String orderNo,
            @AuthenticationPrincipal CustomUserDetails principal
    ) {
        Long userId = principal.getUser().getId();
        return ApiResponse.ok(orderHistoryService.getOrder(userId, orderNo), "주문 상세 조회 성공");
    }
}
