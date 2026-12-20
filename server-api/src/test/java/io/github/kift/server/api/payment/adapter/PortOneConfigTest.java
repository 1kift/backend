package io.github.kift.server.api.payment.adapter;

import io.github.kift.server.api.payment.adapter.out.portone.PortOneConfig;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PortOneConfigTest {

    private final PortOneConfig config = new PortOneConfig();

    @Test
    void 배포에서_API_키가_비어_있으면_서버가_켜지지_않는다() {
        assertThatThrownBy(() -> config.portOnePaymentClient("", "store", profile("prod")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PORTONE_API_SECRET");
    }

    @Test
    void 배포에서_API_키가_있거나_로컬이면_켜진다() {
        assertThatCode(() -> config.portOnePaymentClient("secret", "store", profile("prod"))).doesNotThrowAnyException();
        assertThatCode(() -> config.portOnePaymentClient("", "store", new MockEnvironment())).doesNotThrowAnyException();
    }

    private MockEnvironment profile(String name) {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles(name);
        return environment;
    }
}
