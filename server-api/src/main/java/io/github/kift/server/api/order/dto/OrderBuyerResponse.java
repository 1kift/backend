package io.github.kift.server.api.order.dto;

import io.github.kift.domain.user.entity.UserEntity;

/**
 * 주문 확인 화면의 구매자 정보. 기프티콘을 받을 정보를 결제 전에 확인한다.
 *
 * @param phone 가운데를 가린 연락처 (예: 010-****-5678)
 */
public record OrderBuyerResponse(
        String name,
        String phone,
        String email
) {

    public static OrderBuyerResponse from(UserEntity user) {
        return new OrderBuyerResponse(user.getName(), maskPhone(user.getPhone()), user.getEmail());
    }

    // 숫자만 남겨 앞 3자리와 뒤 4자리만 보여 준다. 8자리 미만이면 가릴 부분이 없어 그대로 둔다.
    static String maskPhone(String phone) {
        if (phone == null) {
            return null;
        }
        String digits = phone.replaceAll("\\D", "");
        if (digits.length() < 8) {
            return phone;
        }
        return digits.substring(0, 3) + "-****-" + digits.substring(digits.length() - 4);
    }
}
