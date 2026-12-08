package io.github.kift.server.api.orders.adapter.in.web;

import io.github.kift.common.web.response.ApiResponse;
import io.github.kift.server.api.auth.userdetails.CustomUserDetails;
import io.github.kift.server.api.orders.adapter.in.web.dto.CreateOrderRequest;
import io.github.kift.server.api.orders.adapter.in.web.dto.CreateOrderResponse;
import io.github.kift.server.api.orders.application.port.in.CreateOrderUseCase;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/orders")
@RequiredArgsConstructor
public class OrderController {
    private final CreateOrderUseCase createOrderUseCase;
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<CreateOrderResponse> create(
            @Valid @RequestBody CreateOrderRequest request,
            @AuthenticationPrincipal CustomUserDetails principal
            ) {
        Long userId = principal.getUser().getId();
        String orderNo = createOrderUseCase.create(userId, request.eventId(), request.productId());
        return ApiResponse.ok(new CreateOrderResponse(orderNo));
    }
}
