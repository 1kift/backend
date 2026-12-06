package io.github.kift.server.api.orders.controller;

import io.github.kift.common.web.response.ApiResponse;
import io.github.kift.server.api.auth.userdetails.CustomUserDetails;
import io.github.kift.server.api.orders.dto.CreateOrderRequest;
import io.github.kift.server.api.orders.dto.CreateOrderResponse;
import io.github.kift.server.api.orders.service.OrderService;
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
    public ApiResponse<CreateOrderResponse> create(
            @Valid @RequestBody CreateOrderRequest request,
            @AuthenticationPrincipal CustomUserDetails principal
            ) {
        Long userId = principal.getUser().getId();
        String orderNo = orderService.create(userId, request.eventId(), request.productId());
        return ApiResponse.ok(new CreateOrderResponse(orderNo));
    }
}
