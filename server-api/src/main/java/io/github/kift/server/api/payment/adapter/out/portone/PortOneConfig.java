package io.github.kift.server.api.payment.adapter.out.portone;

import io.portone.sdk.server.payment.PaymentClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class PortOneConfig {

    @Bean
    public PaymentClient portOnePaymentClient(
            @Value("${portone.api-secret}") String apiSecret,
            @Value("${portone.store-id}") String storeId
    ) {
        return new PaymentClient(apiSecret, "https://api.portone.io", storeId);
    }
}
