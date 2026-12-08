package io.github.kift.server.api.payment.adapter.in.web.dto;

import io.github.kift.server.api.payment.application.port.in.PreparedPayment;

public record PaymentBuyerResponse(
        String name,
        String phone,
        String email
) {
    public static PaymentBuyerResponse from(PreparedPayment prepared) {
        return new PaymentBuyerResponse(prepared.buyerName(), prepared.buyerPhone(), prepared.buyerEmail());
    }
}
