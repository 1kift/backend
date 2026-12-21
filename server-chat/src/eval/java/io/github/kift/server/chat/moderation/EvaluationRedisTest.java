package io.github.kift.server.chat.moderation;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class EvaluationRedisTest {
    @Test
    void 기본_포트와_공용_개발_포트에는_연결하지_않는다() {
        for (int port : new int[]{6379, 16379}) {
            assertThatIllegalArgumentException().isThrownBy(() -> EvaluationRedis.open(port));
        }
    }
}
