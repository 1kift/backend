package io.github.kift.server.api.payment.dto;

import io.github.kift.domain.user.entity.UserEntity;

public record PaymentBuyerResponse(
        String name,
        String phone,
        String email
) {
    public static PaymentBuyerResponse from(UserEntity user) {
        return new PaymentBuyerResponse(user.getName(), user.getPhone(), user.getEmail());
    }
}
