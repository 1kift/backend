package io.github.kift.server.chat.moderation;

import io.github.kift.domain.chat.entity.SanctionReason;
import io.github.kift.server.chat.moderation.ai.Label;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class EmbeddingMessageClassifierTest {
    @Test
    void 음수_유사도도_투표하고_득표수가_같으면_유사도_합으로_정한다() {
        var vectors = Map.of("질문", new float[]{1, 0}, "가", new float[]{1, 0},
                "나", new float[]{-1, 1}, "다", new float[]{-1, 0});
        var model = new EmbeddingModel() {
            @Override
            public EmbeddingResponse call(EmbeddingRequest request) {
                var texts = request.getInstructions();
                return new EmbeddingResponse(IntStream.range(0, texts.size())
                        .mapToObj(i -> new Embedding(vectors.get(texts.get(i)), i)).toList());
            }

            @Override
            public float[] embed(Document document) {
                return vectors.get(document.getText());
            }
        };
        var examples = List.of(new EmbeddingMessageClassifier.Example("다", Label.ABUSE),
                new EmbeddingMessageClassifier.Example("나", Label.ABUSE),
                new EmbeddingMessageClassifier.Example("가", Label.NONE));

        assertThat(new EmbeddingMessageClassifier(model, examples, 3).classify("질문")).contains(SanctionReason.ABUSE);
        assertThat(new EmbeddingMessageClassifier(model, examples, 2).classify("질문")).isEmpty();
    }
}
