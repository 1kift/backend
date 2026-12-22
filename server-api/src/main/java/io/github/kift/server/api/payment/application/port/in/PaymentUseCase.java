package io.github.kift.server.api.payment.application.port.in;

import java.util.List;

public interface PaymentUseCase {
    PreparedPayment prepare(String orderNo, Long userId);

    /** 결제창이 PG 오류를 알려도 포트원 조회로 미결제가 확인된 경우에만 해당 시도를 종료한다. */
    PaymentResult complete(String paymentId, Long userId, boolean pgError);

    void receiveWebhook(PaidWebhook webhook);

    /** 전액 취소 웹훅 처리. 결제만 CANCELLED로 바꾸고 주문은 바꾸지 않는다. */
    void receiveCancelledWebhook(String paymentId, String storeId);

    /**
     * 주문이 만료되고 10분이 지났는데 READY로 남은 결제 번호. 결제 번호 순으로 한 번에 최대 100건.
     * @param afterPaymentId 이 번호 다음부터 찾는다. 처음에는 빈 문자열
     */
    List<String> findUnfinishedPaymentIds(String afterPaymentId);

    /** 주문이 만료된 뒤에도 READY인 결제를 끝낸다. 승인 대기 중이면 READY로 둔다. PortOne 조회나 환불에 실패하면 예외를 던진다. */
    void closeUnfinished(String paymentId);
}
