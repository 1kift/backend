package io.github.kift.server.api.payment.application.port.in;

public record PreparedPayment(
        String paymentId,
        String orderName,
        int totalAmount,
        String currency,
        String payMethod,
        String storeId,
        String channelKey,
        String buyerName,
        String buyerPhone,
        String buyerEmail
) {
}
