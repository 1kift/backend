package io.github.kift.server.api.order.controller;

import io.github.kift.common.web.response.ApiResponse;
import io.github.kift.server.api.auth.userdetails.CustomUserDetails;
import io.github.kift.server.api.order.dto.OrderCreateRequest;
import io.github.kift.server.api.order.dto.OrderCreateResponse;
import io.github.kift.server.api.order.service.OrderService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/orders")
@RequiredArgsConstructor
public class OrderController {

    private final OrderService orderService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<OrderCreateResponse> create(
            @Valid @RequestBody OrderCreateRequest request,
            @AuthenticationPrincipal CustomUserDetails principal
    ) {
        Long userId = principal.getUser().getId();
        return ApiResponse.ok(orderService.create(userId, request.eventId()), "주문이 생성되었습니다.");
    }
}
