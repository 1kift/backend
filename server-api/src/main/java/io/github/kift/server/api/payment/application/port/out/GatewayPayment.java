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

    /** 결제 기록이 없거나, 결제창만 열고 아직 내지 않은 상태 */
    record NotPaid() implements GatewayPayment {
    }

    /** 돈을 내지 않았다고 단정할 수 없는 상태 (승인 대기, 부분 취소 등). 끝내지 말고 다시 확인해야 한다. */
    record Unsettled(String status) implements GatewayPayment {
    }
}
