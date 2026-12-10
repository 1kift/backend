package io.github.kift.server.api.payment.application.port.out;

import java.time.Instant;

/** 결제사에서 조회한 결제 */
public sealed interface GatewayPayment {
    //결제 완료
    record Paid(String transactionId, long amount, String currency, String storeId, Instant paidAt)
            implements GatewayPayment {
    }
    // 환불
    record Cancelled(String transactionId) implements GatewayPayment {
    }

    record Failed(String reason) implements GatewayPayment {
    }

    /** 결제 기록이 없거나, 아직 결제 전이거나, 우리가 처리하지 않는 상태 */
    record NotPaid() implements GatewayPayment {
    }
}
