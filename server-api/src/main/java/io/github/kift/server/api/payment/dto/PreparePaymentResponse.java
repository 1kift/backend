package io.github.kift.server.api.payment.dto;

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
}
