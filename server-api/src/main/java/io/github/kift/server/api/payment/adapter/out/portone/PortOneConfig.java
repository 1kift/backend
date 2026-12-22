package io.github.kift.server.api.payment.adapter.out.portone;

import io.portone.sdk.server.payment.PaymentClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@Configuration
public class PortOneConfig {

    @Bean
    public PaymentClient portOnePaymentClient(
            @Value("${portone.api-secret}") String apiSecret,
            @Value("${portone.store-id}") String storeId,
            Environment environment
    ) {
        // 키가 없으면 결제 확인도 환불도 할 수 없다. 로컬은 그대로 켜지게 두고, 배포에서는 돈만 받는 일이 없게 서버를 켜지 않는다.
        if (apiSecret.isBlank() && environment.matchesProfiles("prod")) {
            throw new IllegalStateException("PORTONE_API_SECRET이 비어 있습니다. 배포(prod)에서는 반드시 넣어야 합니다.");
        }
        return new PaymentClient(apiSecret, "https://api.portone.io", storeId);
    }
}
