package io.github.kift.server.api.payment.controller;

import io.github.kift.server.api.payment.dto.PreparePaymentRequest;
import io.github.kift.server.api.payment.dto.PreparePaymentResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/payments")
@RequiredArgsConstructor
public class PaymentController {

    private final PaymentService paymentService;

    @PostMapping
    public PreparePaymentResponse prepare(
            @Valid @RequestBody PreparePaymentRequest request,
            @SessionAttribute(name = "userId", required=false)Long userId
            ) {
        if(userId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "로그인이 필요합니다.");
        }
        return paymentService.prepare(request.orderNo(), userId);
    }
}
