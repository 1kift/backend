package io.github.kift.server.api.payment.adapter.in.web.dto;

import io.github.kift.server.api.payment.application.port.in.PreparedPayment;

public record PreparePaymentResponse(
        String paymentId,
        String orderName,
        int totalAmount,
        String currency,
        String payment,
        String storeId,
        String channelKey,
        PaymentBuyerResponse buyer
) {
    public static PreparePaymentResponse from(PreparedPayment prepared) {
        return new PreparePaymentResponse(
                prepared.paymentId(),
                prepared.orderName(),
                prepared.totalAmount(),
                prepared.currency(),
                prepared.payMethod(),
                prepared.storeId(),
                prepared.channelKey(),
                PaymentBuyerResponse.from(prepared)
        );
    }
}
