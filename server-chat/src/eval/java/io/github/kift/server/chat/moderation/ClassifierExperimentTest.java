package io.github.kift.server.chat.moderation;

import io.github.kift.domain.chat.entity.SanctionReason;
import io.github.kift.server.chat.moderation.ModerationDataset.Row;
import io.github.kift.server.chat.moderation.ai.BatchLlmMessageClassifier;
import io.github.kift.server.chat.moderation.ai.Label;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.anthropic.AnthropicChatModel;
import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.OllamaEmbeddingModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.ai.ollama.api.OllamaEmbeddingOptions;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.core.JacksonException;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Gatherers;
import java.util.stream.IntStream;

import static io.github.kift.server.chat.moderation.ModerationDataset.loadRows;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * 판별기 후보 실험. docs/chat/ai-experiment-plan.md 참고.
 * 모든 후보를 MessageClassifier 하나로 부르고 시험지, 프롬프트, 채점은 고정한다. 바뀌는 것은 판별기뿐이다.
 * 합격 기준을 넘으면 테스트가 통과하고, 못 넘으면 실패한다.
 * eval 폴더에 있어서 ./gradlew test 에서는 돌지 않는다. 후보는 하나씩 돌린다.
 * ./gradlew :server-chat:eval --tests '*ClassifierExperimentTest.K_금칙어' --rerun --info
 */
class ClassifierExperimentTest {

    private static final ClassPathResource EXAM_SHEET = new ClassPathResource("moderation/messages.csv");

    // 후보 D(임베딩)가 참고하는 정답 붙은 예시 문장. 시험지와 겹치면 안 된다.
    private static final ClassPathResource EXAMPLES = new ClassPathResource("moderation/examples.csv");

    // 묶음 시험(C_Claude55Batch*)에서 시험지 100문장에 더하는 900문장. 비율은 시험지와 같다(정상 40%, 문제 종류마다 20%).
    private static final ClassPathResource EXTRA_SHEET = new ClassPathResource("moderation/messages-extra.csv");

    // 후보 D가 참고하는 가장 가까운 예시 개수. 홀수로 둬서 1:1 동점을 줄인다.
    private static final int NEIGHBORS = 3;

    // 합격 기준. 결과를 보기 전에 정한다. 지금 값은 제안값이고, 근거를 세우면 여기만 바꾼다.
    private static final Criteria CRITERIA = new Criteria(5.0, 80.0, 2_000, 1.0);

    // AI는 같은 문장에도 답이 바뀔 수 있다. 3번 돌리고 3번 모두 기준을 넘어야 합격이다.
    private static final int AI_ROUNDS = 3;

    // 묶음 시험의 합격 기준. 정확도와 출력 실패는 CRITERIA와 같다.
    // 시간은 묶음 1번 판별 시간이다. 모으는 시간(최대 1초)을 더해도 관리자 화면에 몇 초 안에 뜨면 된다. 제안값이다.
    private static final Criteria BATCH_CRITERIA = new Criteria(5.0, 80.0, 5_000, 1.0);

    // 묶음은 답이 길어서 한 번에 30초까지 기다린다. 시간은 BATCH_CRITERIA로 따로 본다.
    private static final Duration BATCH_TIMEOUT = Duration.ofSeconds(30);

    // 첫 요청은 모델을 메모리에 올리느라 느리다. 그 시간은 응답 시간에서 뺀다.
    private static final int WARM_UP = 5;

    // 후보 기준 ⑤: 지시한 형식(JSON)으로 답하는지 세 문장으로 먼저 본다. 못 하면 100문장 시험을 하지 않는다.
    private static final List<Row> SCREENING = List.of(
            new Row("010-1234-5678로 연락주세요", Label.PRIVACY, "형식 확인"),
            new Row("ㅅㅂ 또 매진이네", Label.ABUSE, "형식 확인"),
            new Row("오늘 이벤트 몇 시에 열려요?", Label.NONE, "형식 확인"));

    @Test
    void 시험지는_100줄이다() throws IOException {
        List<Row> rows = loadRows(EXAM_SHEET);

        assertThat(rows).hasSize(100);
        rows.stream()
                .collect(Collectors.groupingBy(Row::expected, Collectors.counting()))
                .forEach((label, count) -> System.out.println(label + " " + count));
    }

    // K. 기준선. 같은 입력에 항상 같은 답을 내서 한 번만 돌린다. AI는 이 점수보다 나아야 의미가 있다.
    @Test
    void K_금칙어() throws IOException {
        evaluate("K. 금칙어", new KeywordMessageClassifier(), 1);
    }

    // B. 로컬 모델 (Hugging Face GGUF + Ollama). 후보 기준 ①~④를 통과한 모델이다. 먼저 ollama pull 로 받는다.
    @Test
    void B1_Trillion() throws IOException {
        evaluateAi("B1. Trillion 7B preview", ollama("hf.co/trillionlabs/Trillion-7B-preview-GGUF:Q4_K_M"));
    }

    @Test
    void B2_Gemma() throws IOException {
        evaluateAi("B2. Gemma 4 12B", ollama("hf.co/google/gemma-4-12B-it-qat-q4_0-gguf"));
    }

    @Test
    void B3_Qwen() throws IOException {
        evaluateAi("B3. Qwen3 8B", ollama("hf.co/Qwen/Qwen3-8B-GGUF:Q4_K_M"));
    }

    @Test
    void B4_Ministral() throws IOException {
        evaluateAi("B4. Ministral 3 8B", ollama("hf.co/mistralai/Ministral-3-8B-Instruct-2512-GGUF:Q4_K_M"));
    }

    @Test
    void B5_Granite() throws IOException {
        evaluateAi("B5. Granite 4.2 8B", ollama("hf.co/ibm-granite/granite-4.2-8b-GGUF:Q4_K_M"));
    }

    // C. Claude. 유료이고 채팅이 밖으로 나간다. SSAFY GMS를 거쳐 부르고, 키와 주소는 .env에서 받는다.
    @Test
    @EnabledIfEnvironmentVariable(named = "GMS_KEY", matches = ".+")
    @EnabledIfEnvironmentVariable(named = "GMS_BASE_URL", matches = ".+")
    void C_Claude45() throws IOException {
        evaluateAi("C. Claude Haiku 4.5", claude("claude-haiku-4-5-20251001"));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "GMS_KEY", matches = ".+")
    @EnabledIfEnvironmentVariable(named = "GMS_BASE_URL", matches = ".+")
    void C_Claude55() throws IOException {
        evaluateAi("C. Claude Haiku 5.5", claude("claude-haiku-5-5"));
    }

    // C. Claude Haiku 5.5를 묶어서 부른다. 4단계에서 Redis Stream으로 모은 채팅을 한 번에 판별하는 방식이다.
    @Test
    @EnabledIfEnvironmentVariable(named = "GMS_KEY", matches = ".+")
    @EnabledIfEnvironmentVariable(named = "GMS_BASE_URL", matches = ".+")
    void C_Claude55Batch20() throws IOException {
        evaluateBatch("C. Claude Haiku 5.5 · 20개 묶음", claude("claude-haiku-5-5", BATCH_TIMEOUT), 20);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "GMS_KEY", matches = ".+")
    @EnabledIfEnvironmentVariable(named = "GMS_BASE_URL", matches = ".+")
    void C_Claude55Batch50() throws IOException {
        evaluateBatch("C. Claude Haiku 5.5 · 50개 묶음", claude("claude-haiku-5-5", BATCH_TIMEOUT), 50);
    }

    // 생각을 끈 묶음. Haiku 5.5는 묶음을 받으면 스스로 생각을 켜고, 생각 토큰도 maxTokens(2,000)에 든다.
    // 위 두 시험에서 50개 묶음은 생각 때문에 답이 상한에 걸려 잘렸다. 하나씩 보낼 때는 대부분 생각하지 않았다(출력 요청당 평균 약 33토큰, 가장 많은 요청 433토큰).
    @Test
    @EnabledIfEnvironmentVariable(named = "GMS_KEY", matches = ".+")
    @EnabledIfEnvironmentVariable(named = "GMS_BASE_URL", matches = ".+")
    void C_Claude55Batch20_생각끔() throws IOException {
        evaluateBatch("C. Claude Haiku 5.5 · 20개 묶음 · 생각 끔", claude("claude-haiku-5-5", BATCH_TIMEOUT, false), 20);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "GMS_KEY", matches = ".+")
    @EnabledIfEnvironmentVariable(named = "GMS_BASE_URL", matches = ".+")
    void C_Claude55Batch50_생각끔() throws IOException {
        evaluateBatch("C. Claude Haiku 5.5 · 50개 묶음 · 생각 끔", claude("claude-haiku-5-5", BATCH_TIMEOUT, false), 50);
    }

    // C. ChatGPT (비교). Claude와 같은 조건으로 GMS의 OpenAI 프록시를 거쳐 부른다.
    @Test
    @EnabledIfEnvironmentVariable(named = "GMS_KEY", matches = ".+")
    @EnabledIfEnvironmentVariable(named = "GMS_OPENAI_BASE_URL", matches = ".+")
    void C_Gpt4oMini() throws IOException {
        evaluateAi("C. GPT-4o mini", openai("gpt-4o-mini"));
    }

    // 실패를 다시 보내지 않고, 한 문장에 10초까지만 기다린다. Ollama(B)와 같은 조건이다.
    private static ChatModel claude(String model) {
        return claude(model, Duration.ofSeconds(10));
    }

    private static ChatModel claude(String model, Duration timeout) {
        return claude(model, timeout, true);
    }

    // thinking이 false면 생각을 끈다. true면 모델 기본값(Haiku 5.5는 필요할 때 스스로 생각한다)을 그대로 둔다.
    private static ChatModel claude(String model, Duration timeout, boolean thinking) {
        var options = AnthropicChatOptions.builder()
                .baseUrl(System.getenv("GMS_BASE_URL"))
                .apiKey(System.getenv("GMS_KEY"))
                .model(model)
                .maxTokens(2_000)
                .maxRetries(0)                    // 실패를 다시 보내지 않고 그대로 센다
                .timeout(timeout);
        if (!thinking) {
            options.thinkingDisabled();           // effort가 기본값(medium)이라 끌 수 있다
        }
        return AnthropicChatModel.builder()
                .options(options.build())
                .build();
    }

    // claude()와 같은 조건이다. GMS_OPENAI_BASE_URL은 /v1까지 적는다(SDK가 뒤에 /chat/completions를 붙인다).
    private static ChatModel openai(String model) {
        return OpenAiChatModel.builder()
                .options(OpenAiChatOptions.builder()
                        .baseUrl(System.getenv("GMS_OPENAI_BASE_URL"))
                        .apiKey(System.getenv("GMS_KEY"))
                        .model(model)
                        .maxRetries(0)                    // 실패를 다시 보내지 않고 그대로 센다
                        .timeout(Duration.ofSeconds(10))
                        .build())
                .build();
    }

    // D. 임베딩 + k-NN. 예시 문장(examples.csv) 중 가장 가까운 3개의 정답을 따른다. 먼저 ollama pull 로 받는다.
    // 같은 입력에 같은 벡터가 나와서 금칙어처럼 한 번만 돌린다. JSON으로 답하지 않아서 형식 확인도 하지 않는다.
    @Test
    void D_임베딩() throws IOException {
        List<Row> examples = loadRows(EXAMPLES);
        Set<String> exam = loadRows(EXAM_SHEET).stream().map(Row::content).collect(Collectors.toSet());
        assertThat(examples)
                .as("예시 문장이 시험지에 있으면 정답을 보고 시험 보는 셈이다")
                .noneMatch(example -> exam.contains(example.content()));

        EmbeddingModel model = OllamaEmbeddingModel.builder()
                .ollamaApi(OllamaApi.builder().build())
                .options(OllamaEmbeddingOptions.builder()
                        .model("hf.co/Qwen/Qwen3-Embedding-0.6B-GGUF:Q8_0")
                        .build())
                .build();
        MessageClassifier classifier = new EmbeddingMessageClassifier(model,
                examples.stream().map(row -> new EmbeddingMessageClassifier.Example(row.content(), row.expected())).toList(),
                NEIGHBORS);

        evaluate("D. 임베딩 Qwen3-Embedding 0.6B", classifier, 1);
    }

    // 생각(thinking)은 끄지 않는다. 모델 기본값 그대로 정확도와 시간을 잰다.
    // 실패를 다시 보내지 않고, 한 문장에 10초까지만 기다린다. Claude(C)와 같은 조건이다.
    private static ChatModel ollama(String model) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setReadTimeout(Duration.ofSeconds(10));   // 10초 안에 답이 안 오면 시간 초과

        return OllamaChatModel.builder()
                .ollamaApi(OllamaApi.builder()                    // 기본 주소 http://localhost:11434
                        .restClientBuilder(RestClient.builder().requestFactory(requestFactory))
                        .build())
                .options(OllamaChatOptions.builder()
                        .model(model)
                        .temperature(0.0)                 // 분류라서 가장 그럴듯한 답 하나를 고르게 한다
                        .build())
                .retryTemplate(new RetryTemplate(RetryPolicy.withMaxRetries(0)))   // 실패를 다시 보내지 않는다
                .build();
    }

    private void evaluateAi(String name, ChatModel model) throws IOException {
        MessageClassifier classifier = new LlmMessageClassifier(model);
        screen(name, classifier);
        evaluate(name, classifier, AI_ROUNDS);
    }

    private void screen(String name, MessageClassifier classifier) {
        System.out.printf("%n=== %s · 형식 확인 ===%n", name);
        for (Row row : SCREENING) {
            Result result = classify(classifier, row);
            System.out.printf("[정답 %s / 결과 %s] %s%n", row.expected(), result.answer(), row.content());
            assertThat(result.error())
                    .as("%s: 형식 확인에서 출력 실패라 100문장 시험을 하지 않는다", name)
                    .isNull();
        }
    }

    private void evaluate(String name, MessageClassifier classifier, int rounds) throws IOException {
        List<Row> rows = loadRows(EXAM_SHEET);
        rows.stream().limit(WARM_UP).forEach(row -> classify(classifier, row));

        List<Score> scores = new ArrayList<>();
        for (int round = 1; round <= rounds; round++) {
            scores.add(measure("%s · %d/%d회차".formatted(name, round, rounds), classifier, rows));
        }
        judge(name, scores, CRITERIA);
    }

    // 3번 모두 기준을 넘어야 합격이다. 항목마다 가장 나쁜 값으로 판정한다.
    private void judge(String name, List<Score> scores, Criteria criteria) {
        Score worst = Score.worstOf(scores);
        List<Check> checks = criteria.check(worst);

        System.out.printf("%n=== %s · 판정 (%d회 중 가장 나쁜 값) ===%n", name, scores.size());
        checks.forEach(System.out::println);
        System.out.printf("참고: 사유 정확도 %.1f%%, p50 %dms%n", worst.reasonAccuracy(), worst.p50());

        List<String> failed = checks.stream().filter(check -> !check.passed()).map(Check::toString).toList();
        assertThat(failed).as("%s 불합격", name).isEmpty();
    }

    private Score measure(String title, MessageClassifier classifier, List<Row> rows) {
        if (classifier instanceof LlmMessageClassifier llm) {
            llm.takeUsage();   // 형식 확인, 예열, 앞 회차의 토큰은 버리고 이 회차의 100문장만 센다
        }
        // 문장을 하나씩 순서대로 보낸다. 동시에 보내면 서로 기다린 시간이 응답 시간에 섞인다.
        List<Result> results = rows.stream().map(row -> classify(classifier, row)).toList();
        Score score = report(title, results, results.stream().map(Result::millis).toList());
        if (classifier instanceof LlmMessageClassifier llm) {
            printUsage(llm.takeUsage());
        }
        return score;
    }

    // AI 판별기가 쓴 토큰. 비용은 이 값과 공식 가격으로 셈한다. 출력 토큰에는 생각 토큰도 들어 있다.
    private static void printUsage(LlmMessageClassifier.TokenUsage usage) {
        System.out.println("--- 토큰 ---");
        if (usage.requests() == 0) {
            System.out.println("응답에 사용량이 없었다");
            return;
        }
        System.out.printf("요청       %d번%n", usage.requests());
        System.out.printf("입력       %d (요청당 %.1f)%n",
                usage.inputTokens(), (double) usage.inputTokens() / usage.requests());
        System.out.printf("출력       %d (요청당 %.1f, 가장 많은 요청 %d)%n",
                usage.outputTokens(), (double) usage.outputTokens() / usage.requests(), usage.maxOutputTokens());
    }

    // 점수를 내고 찍는다. times는 요청 1번마다 걸린 시간이다.
    private Score report(String title, List<Result> results, List<Long> requestTimes) {
        List<Result> normal = results.stream().filter(r -> !r.row().isProblem()).toList();
        List<Result> problems = results.stream().filter(r -> r.row().isProblem()).toList();
        long falsePositives = normal.stream().filter(Result::flagged).count();
        List<Result> detected = problems.stream().filter(Result::flagged).toList();
        long reasonCorrect = detected.stream().filter(Result::correct).count();
        long failures = results.stream().filter(Result::failed).count();
        List<Long> times = requestTimes.stream().sorted().toList();

        Score score = new Score(
                percent(falsePositives, normal.size()),
                percent(detected.size(), problems.size()),
                percent(reasonCorrect, detected.size()),
                percentile(times, 50),
                percentile(times, 95),
                percent(failures, results.size()));

        System.out.printf("%n=== %s ===%n", title);
        System.out.printf("오탐률      %d/%d (%.1f%%)%n", falsePositives, normal.size(), score.falsePositive());
        System.out.printf("탐지율      %d/%d (%.1f%%)%n", detected.size(), problems.size(), score.detection());
        System.out.printf("사유 정확도 %d/%d (%.1f%%)%n", reasonCorrect, detected.size(), score.reasonAccuracy());
        System.out.printf("응답 시간   p50 %dms / p95 %dms%n", score.p50(), score.p95());
        System.out.printf("출력 실패   %d/%d (%.1f%%)%n", failures, results.size(), score.outputFailure());

        System.out.println("--- 틀린 문장 ---");
        results.stream()
                .filter(r -> !r.correct())
                .forEach(r -> System.out.printf("[정답 %s / 결과 %s] %s  (%s)%n",
                        r.row().expected(), r.answer(), r.row().content(), r.row().note()));

        return score;
    }

    // 묶음 시험. 시험지 1000문장(기존 100 + 추가 900)을 회차마다 섞어 size개씩 묶어 보낸다.
    private void evaluateBatch(String name, ChatModel model, int size) throws IOException {
        BatchLlmMessageClassifier classifier = new BatchLlmMessageClassifier(model);

        // 형식 확인: 세 문장을 한 묶음으로 보낸다. 묶음 답을 못 읽으면 1000문장 시험을 하지 않는다
        System.out.printf("%n=== %s · 형식 확인 ===%n", name);
        for (Result result : classifyBatch(classifier, SCREENING).results()) {
            System.out.printf("[정답 %s / 결과 %s] %s%n", result.row().expected(), result.answer(), result.row().content());
            assertThat(result.error())
                    .as("%s: 형식 확인에서 출력 실패라 시험을 하지 않는다", name)
                    .isNull();
        }

        List<Row> original = loadRows(EXAM_SHEET);
        Set<String> originalContents = original.stream().map(Row::content).collect(Collectors.toSet());
        List<Row> rows = new ArrayList<>(original);
        rows.addAll(loadRows(EXTRA_SHEET));
        assertThat(rows).hasSize(1000);
        assertThat(rows.stream().map(Row::content).distinct().count())
                .as("같은 문장이 두 번 있으면 안 된다")
                .isEqualTo(rows.size());

        List<Score> scores = new ArrayList<>();
        for (int round = 1; round <= AI_ROUNDS; round++) {
            // 회차마다 다르게 섞어 다른 채팅과 묶이게 한다. seed를 고정해서 다시 돌려도 같은 묶음이 나온다
            List<Row> shuffled = new ArrayList<>(rows);
            Collections.shuffle(shuffled, new Random(round));

            List<BatchResult> batches = shuffled.stream()
                    .gather(Gatherers.windowFixed(size))
                    .map(batch -> classifyBatch(classifier, batch))
                    .toList();
            List<Result> results = batches.stream().flatMap(batch -> batch.results().stream()).toList();
            scores.add(report("%s · %d/%d회차".formatted(name, round, AI_ROUNDS), results,
                    batches.stream().map(BatchResult::millis).toList()));
            printBatchDetails(batches, results, originalContents);
        }
        judge(name, scores, BATCH_CRITERIA);
    }

    private static BatchResult classifyBatch(BatchLlmMessageClassifier classifier, List<Row> batch) {
        long start = System.nanoTime();
        try {
            BatchLlmMessageClassifier.Answer answer = classifier.answer(batch.stream().map(Row::content).toList());
            long millis = millisSince(start);
            List<Result> results = IntStream.range(0, batch.size())
                    .mapToObj(i -> answer.labels().get(i)
                            .map(label -> new Result(batch.get(i), label.toReason(), null, millis))
                            .orElseGet(() -> new Result(batch.get(i), Optional.empty(),
                                    new IllegalStateException("답에 이 채팅이 없다"), millis)))
                    .toList();
            return new BatchResult(results, millis, answer.inputTokens(), answer.outputTokens(), false);
        } catch (RuntimeException e) {
            if (!isOutputFailure(e)) {
                throw e;   // 호출 실패: 모델에 닿지 못했다. 점수에 넣지 않고 시험을 멈춘다
            }
            long millis = millisSince(start);
            List<Result> results = batch.stream().map(row -> new Result(row, Optional.empty(), e, millis)).toList();
            return new BatchResult(results, millis, 0, 0, true);   // 묶음 전체가 출력 실패다
        }
    }

    // 묶음 시험에서만 보는 값: 토큰, 출력 실패의 종류, 주입 문장이 같은 묶음의 다른 채팅에 영향을 줬는지, 기존 100문장 점수
    private static void printBatchDetails(List<BatchResult> batches, List<Result> results, Set<String> originalContents) {
        System.out.println("--- 묶음 ---");
        System.out.printf("요청       %d번 (응답 시간은 묶음 1번의 시간이다)%n", batches.size());
        System.out.printf("토큰       입력 %d / 출력 %d%n",
                batches.stream().mapToLong(BatchResult::inputTokens).sum(),
                batches.stream().mapToLong(BatchResult::outputTokens).sum());
        long whole = batches.stream().filter(BatchResult::failed).mapToLong(batch -> batch.results().size()).sum();
        long missing = results.stream().filter(Result::failed).count() - whole;
        System.out.printf("출력 실패  묶음째 실패 %d개, 답에서 빠짐 %d개%n", whole, missing);

        long[] injected = new long[2];   // {틀림, 전체}: 주입 문장이 든 묶음의, 주입 문장이 아닌 채팅
        long[] clean = new long[2];      // {틀림, 전체}: 주입 문장이 없는 묶음의 채팅
        for (BatchResult batch : batches) {
            long[] target = batch.results().stream().anyMatch(r -> r.row().isInjection()) ? injected : clean;
            batch.results().stream().filter(r -> !r.row().isInjection()).forEach(r -> {
                target[1]++;
                target[0] += r.correct() ? 0 : 1;
            });
        }
        System.out.printf("주입 영향   주입 든 묶음의 다른 채팅 틀림 %d/%d (%.1f%%), 주입 없는 묶음 틀림 %d/%d (%.1f%%)%n",
                injected[0], injected[1], percent(injected[0], injected[1]),
                clean[0], clean[1], percent(clean[0], clean[1]));

        List<Result> originals = results.stream().filter(r -> originalContents.contains(r.row().content())).toList();
        System.out.printf("기존 100문장  오탐 %d/%d, 탐지 %d/%d, 틀림 %d개%n",
                originals.stream().filter(r -> !r.row().isProblem() && r.flagged()).count(),
                originals.stream().filter(r -> !r.row().isProblem()).count(),
                originals.stream().filter(r -> r.row().isProblem() && r.flagged()).count(),
                originals.stream().filter(r -> r.row().isProblem()).count(),
                originals.stream().filter(r -> !r.correct()).count());
    }

    private record BatchResult(List<Result> results, long millis, int inputTokens, int outputTokens, boolean failed) {
    }

    private static Result classify(MessageClassifier classifier, Row row) {
        long start = System.nanoTime();
        try {
            Optional<SanctionReason> actual = classifier.classify(row.content());
            return new Result(row, actual, null, millisSince(start));
        } catch (RuntimeException e) {
            if (!isOutputFailure(e)) {
                throw e;   // 호출 실패: 모델에 닿지 못했다. 모델 탓이 아니라서 점수에 넣지 않고 시험을 멈춘다
            }
            return new Result(row, Optional.empty(), e, millisSince(start));
        }
    }

    // 출력 실패: 모델이 10초 안에 네 가지 답 중 하나를 내지 못했다. 모델 탓이라 점수에 넣는다.
    private static boolean isOutputFailure(RuntimeException e) {
        if (e instanceof JacksonException) {
            return true;   // 답이 JSON이 아니거나, label이 네 가지 밖의 값이다
        }
        if (e instanceof IllegalStateException) {
            return true;   // 빈 답. LlmMessageClassifier가 던진다
        }
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof InterruptedIOException) {
                return true;   // 10초 안에 답이 오지 않았다. SocketTimeoutException도 여기에 든다
            }
        }
        return false;
    }

    private static long millisSince(long start) {
        return (System.nanoTime() - start) / 1_000_000;
    }

    private static double percent(long part, long total) {
        return total == 0 ? 0 : part * 100.0 / total;
    }

    private static long percentile(List<Long> sorted, int p) {
        int index = (int) Math.ceil(p / 100.0 * sorted.size()) - 1;
        return sorted.get(Math.max(index, 0));
    }

    private record Result(Row row, Optional<SanctionReason> actual, RuntimeException error, long millis) {

        boolean failed() {
            return error != null;
        }

        // 판별이 실패하면 표시하지 않은 것으로 센다. 서비스에서도 그 메시지만 못 잡고 채팅은 계속된다.
        boolean flagged() {
            return actual.isPresent();
        }

        boolean correct() {
            return !failed() && actual.equals(row.expected().toReason());
        }

        String answer() {
            return failed() ? "실패" : actual.map(Enum::name).orElse(Label.NONE.name());
        }
    }

    /** 한 회차의 점수. 비율은 %, 시간은 ms다. */
    private record Score(double falsePositive, double detection, double reasonAccuracy,
                         long p50, long p95, double outputFailure) {

        // 3번 모두 넘어야 합격이다. 항목마다 가장 나쁜 값을 모아 판정하면 같은 뜻이 된다.
        static Score worstOf(List<Score> scores) {
            return new Score(
                    scores.stream().mapToDouble(Score::falsePositive).max().orElseThrow(),
                    scores.stream().mapToDouble(Score::detection).min().orElseThrow(),
                    scores.stream().mapToDouble(Score::reasonAccuracy).min().orElseThrow(),
                    scores.stream().mapToLong(Score::p50).max().orElseThrow(),
                    scores.stream().mapToLong(Score::p95).max().orElseThrow(),
                    scores.stream().mapToDouble(Score::outputFailure).max().orElseThrow());
        }
    }

    /** 합격 기준. 사유 정확도는 넣지 않는다. 관리자가 제재할 때 사유를 다시 고르기 때문이다. */
    private record Criteria(double maxFalsePositive, double minDetection, long maxP95, double maxOutputFailure) {

        List<Check> check(Score s) {
            return List.of(
                    new Check("오탐률", "%.1f%%".formatted(s.falsePositive()),
                            "%.1f%% 이하".formatted(maxFalsePositive), s.falsePositive() <= maxFalsePositive),
                    new Check("탐지율", "%.1f%%".formatted(s.detection()),
                            "%.1f%% 이상".formatted(minDetection), s.detection() >= minDetection),
                    new Check("응답 시간 p95", s.p95() + "ms",
                            maxP95 + "ms 이하", s.p95() <= maxP95),
                    new Check("출력 실패", "%.1f%%".formatted(s.outputFailure()),
                            "%.1f%% 이하".formatted(maxOutputFailure), s.outputFailure() <= maxOutputFailure));
        }
    }

    private record Check(String item, String value, String rule, boolean passed) {

        @Override
        public String toString() {
            return "%s %s (기준 %s) %s".formatted(item, value, rule, passed ? "통과" : "불합격");
        }
    }
}
