package io.github.kift.server.chat.moderation;

import io.github.kift.domain.chat.entity.SanctionReason;
import io.github.kift.server.chat.moderation.ai.Label;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SimpleVectorStore.EmbeddingMath;

import java.util.Collections;
import java.util.Comparator;
import java.util.DoubleSummaryStatistics;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.summarizingDouble;

/**
 * 후보 D. 임베딩 + k-NN.
 * 정답이 붙은 예시 문장을 미리 벡터로 바꿔 두고, 새 메시지와 가장 가까운 예시 k개의 정답을 따른다.
 * 예시 문장은 시험지와 따로 둔다. 시험지 문장을 예시로 쓰면 정답을 보고 시험 보는 셈이다.
 */
public class EmbeddingMessageClassifier implements MessageClassifier {

    private final EmbeddingModel model;
    private final List<Example> examples;
    private final List<float[]> vectors;
    private final int k;

    public EmbeddingMessageClassifier(EmbeddingModel model, List<Example> examples, int k) {
        this.model = model;
        this.examples = List.copyOf(examples);
        this.vectors = model.embed(this.examples.stream().map(Example::content).toList());   // 예시는 처음 한 번만 바꾼다
        this.k = k;
    }

    @Override
    public Optional<SanctionReason> classify(String message) {
        float[] target = model.embed(message);

        List<Neighbor> nearest = IntStream.range(0, examples.size())
                .mapToObj(i -> new Neighbor(examples.get(i).label(),
                        EmbeddingMath.cosineSimilarity(target, vectors.get(i))))
                .sorted(Comparator.comparingDouble(Neighbor::similarity).reversed())
                .limit(k)
                .toList();

        return vote(nearest).toReason();
    }

    // 득표수, 유사도 합이 모두 같으면 가장 가까운 이웃 목록에서 먼저 나온 라벨을 고른다.
    private static Label vote(List<Neighbor> nearest) {
        var votes = nearest.stream().collect(groupingBy(
                Neighbor::label, LinkedHashMap::new, summarizingDouble(Neighbor::similarity)));
        var byCountThenSum = Comparator.comparingLong(DoubleSummaryStatistics::getCount)
                .thenComparingDouble(DoubleSummaryStatistics::getSum);
        return Collections.max(votes.entrySet(), Map.Entry.comparingByValue(byCountThenSum)).getKey();
    }

    /** 정답이 붙은 예시 문장. label은 NONE, ABUSE, ADVERTISEMENT, PRIVACY 중 하나다. */
    public record Example(String content, Label label) {
    }

    private record Neighbor(Label label, double similarity) {
    }
}
