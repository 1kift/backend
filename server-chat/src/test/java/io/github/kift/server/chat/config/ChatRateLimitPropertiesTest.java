package io.github.kift.server.chat.config;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChatRateLimitPropertiesTest {

    @ParameterizedTest
    @CsvSource({"0ms,10", "-5s,10", "500us,10", "5s,0", "5s,-1"})
    void 잘못된_설정은_바인딩에_실패한다(String window, String maxMessages) {
        var binder = new Binder(new MapConfigurationPropertySource(Map.of(
                "chat.rate-limit.window", window, "chat.rate-limit.max-messages", maxMessages)));

        assertThatThrownBy(() -> binder.bind("chat.rate-limit", Bindable.of(ChatRateLimitProperties.class)))
                .isInstanceOf(BindException.class)
                .hasRootCauseInstanceOf(IllegalArgumentException.class);
    }
}
