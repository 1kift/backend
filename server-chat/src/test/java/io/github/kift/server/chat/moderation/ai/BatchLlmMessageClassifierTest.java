package io.github.kift.server.chat.moderation.ai;

import io.github.kift.domain.chat.entity.SanctionReason;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class BatchLlmMessageClassifierTest {
    @Test
    void 단독_표현과_변형된_표현을_그대로_보내고_모델의_판정을_따른다() {
        var classifier = new BatchLlmMessageClassifier(prompt -> {
            assertThat(prompt.getUserMessage().getText()).contains("씨발!", "쓰바로마 제제이야", "시발점이 어디예요?");
            // 단독 욕설에도 일부러 NONE을 돌려줘서 로컬 규칙이 판정을 덮어쓰지 않는지 확인한다.
            var reply = new AssistantMessage("""
                    {"results":[{"id":1,"label":"NONE"},{"id":2,"label":"ABUSE"},{"id":3,"label":"NONE"}]}
                    """);
            return new ChatResponse(List.of(new Generation(reply)));
        });

        var verdicts = classifier.classifyAll(List.of("씨발!", "쓰바로마 제제이야", "시발점이 어디예요?"));

        assertThat(verdicts).hasSize(3)
                .containsEntry(0, Optional.empty())
                .containsEntry(1, Optional.of(SanctionReason.ABUSE))
                .containsEntry(2, Optional.empty());
    }

    @Test
    void 빈_항목이_있어도_다른_채팅의_답은_원래_순서에_맞춘다() {
        var reply = new AssistantMessage("""
                {"results":[{"id":3,"label":"NONE"},null,{"id":1,"label":"ABUSE"}]}
                """);
        var classifier = new BatchLlmMessageClassifier(prompt -> new ChatResponse(List.of(new Generation(reply))));

        var verdicts = classifier.classifyAll(List.of("첫 번째", "두 번째", "세 번째"));

        assertThat(verdicts).hasSize(2)
                .containsEntry(0, Optional.of(SanctionReason.ABUSE))
                .containsEntry(2, Optional.empty())
                .doesNotContainKey(1);
    }
}
