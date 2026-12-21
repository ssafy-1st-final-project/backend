package com.travelcanvas.backend.model.service.eval;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.travelcanvas.backend.config.EvaluationTracing;
import com.travelcanvas.backend.model.service.arrange.ArrangementReplay;
import com.travelcanvas.backend.model.service.eval.ArrangementDataset.Input;
import com.travelcanvas.backend.model.service.eval.ArrangementDataset.Scenario;
import com.travelcanvas.backend.model.service.eval.ArrangementMetrics.Axis;
import com.travelcanvas.backend.model.service.eval.ArrangementMetrics.Group;
import com.travelcanvas.backend.model.service.tracing.AiTracing;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.json.JsonMapper;

/** 명시적인 -Dtest=ArrangementEvaluation 실행에서만 저장소에 결과를 쓴다. */
@Tag("eval")
class ArrangementEvaluation {
    enum Method { G0, G1 }

    record Options(String runId, String dataset, List<Method> methods, Set<String> scenarios, int repeat) {
        Options {
            PlanEvaluation.Options.checkId(runId);
            PlanEvaluation.Options.checkId(dataset);
            scenarios.forEach(PlanEvaluation.Options::checkId);
            if (repeat < 1 || methods.isEmpty() || Set.copyOf(methods).size() != methods.size()) {
                throw new IllegalArgumentException("정리 평가 방식과 반복 횟수를 확인하세요.");
            }
        }

        static Options parse(Properties args) {
            if (!"DEV".equals(args.getProperty("eval.purpose", "DEV")) || args.containsKey("eval.replay")) {
                throw new IllegalArgumentException("DEV 고정 응답만 지원합니다.");
            }
            String ids = args.getProperty("eval.scenarios");
            return new Options(args.getProperty("eval.runId", "cards-" + UUID.randomUUID()),
                    args.getProperty("eval.dataset", "cards-smoke"),
                    Arrays.stream(args.getProperty("eval.methods", "G0,G1").split(",", -1))
                            .map(String::trim).map(Method::valueOf).toList(),
                    ids == null ? Set.of() : Arrays.stream(ids.split(",", -1))
                            .map(String::trim).collect(Collectors.toUnmodifiableSet()),
                    Integer.parseInt(args.getProperty("eval.repeat", "1")));
        }
    }

    private final JsonMapper json = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
                    DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS).build();

    @Test
    void evaluate() throws Exception {
        var options = Options.parse(System.getProperties());
        var root = Path.of("eval");
        var version = EvaluationVersion.forCards(root, options.dataset());
        try (var tracing = EvaluationTracing.open(Boolean.getBoolean("eval.langfuse"))) {
            System.out.println("Card evaluation (FIXED) " + run(root, options, version, tracing));
        }
    }

    /** 입력 검증과 모든 시나리오의 계산이 성공한 뒤 CSV를 공개하고 점수를 보낸다. */
    Path run(Path root, Options options, EvaluationVersion version, EvaluationTracing tracing)
            throws IOException, NoSuchAlgorithmException {
        var replay = new ArrangementReplay(json);
        String raw = Files.readString(root.resolve("datasets").resolve(options.dataset() + ".json"));
        var scenarios = ArrangementDataset.select(json, raw, options.scenarios());
        scenarios.forEach(s -> s.validate(replay, options.methods().contains(Method.G1)));
        var report = new Report(options, version, EvaluationVersion.hash(raw));
        Path output;
        try (var files = new EvaluationFiles(root, options.runId())) {
            for (var scenario : scenarios) {
                var cards = scenario.cards().stream().map(Input::toCard).toList();
                String pair = EvaluationVersion.hash(json.writeValueAsString(List.of(cards, scenario.answers())));
                for (int index = 0; index < options.repeat(); index++) {
                    for (var method : options.methods()) {
                        try (var trace = tracing.tracing().start("cards-fixed", AiTracing.Source.TEAM_SYNTHETIC,
                                method.name(), options.runId())) {
                            trace.count("repetition", index + 1);
                            try {
                                var reply = method == Method.G1 ? scenario.fixedResponse() : null;
                                var prediction = replay.classify(cards, reply, trace);
                                report.add(scenario, pair, method, index + 1, trace.traceId(), prediction);
                            } catch (RuntimeException failure) {
                                trace.fail();
                                throw failure;
                            }
                        }
                    }
                }
            }
            output = files.publish(null, report.csv.toString());
        }
        report.scores.forEach(score -> score.metrics().send(tracing, score.traceId()));
        return output;
    }

    private record Score(String traceId, ArrangementMetrics metrics) {
    }

    private static final class Report {
        private final LinkedHashMap<String, Object> fields = new LinkedHashMap<>();
        private final StringBuilder csv = new StringBuilder();
        private final List<Score> scores = new ArrayList<>();

        Report(Options options, EvaluationVersion version, String datasetHash) {
            fields.put("run_id", options.runId());
            fields.put("run_purpose", "DEV");
            fields.put("execution_mode", "FIXED");
            fields.put("git_commit", version.commit());
            fields.put("git_dirty", version.dirty());
            fields.put("standards_hash", version.standardsHash());
            fields.put("method_hash", version.methodHash());
            fields.put("dataset", options.dataset());
            fields.put("dataset_hash", datasetHash);
            fields.put("cost_usd", 0);
        }

        /** 한 번 분류한 결과를 여섯 집단으로 나눈다. 카드 원문과 정답은 CSV에 쓰지 않는다. */
        void add(Scenario scenario, String pair, Method method, int index, String traceId,
                 ArrangementReplay.Prediction prediction) {
            fields.put("scenario_id", scenario.id());
            fields.put("cards_hash", pair);
            fields.put("repetition", index);
            fields.put("method", method);
            fields.put("model", Objects.requireNonNullElse(prediction.result().model(), "NONE"));
            fields.put("prompt_hash", prediction.result().hash());
            fields.put("trace_id", traceId);
            for (var axis : Axis.values()) {
                for (var group : Group.values()) {
                    var metrics = new ArrangementMetrics(scenario, prediction, axis, group);
                    metrics.appendTo(fields);
                    scores.add(new Score(traceId, metrics));
                    if (csv.isEmpty()) {
                        csv.append(String.join(",", fields.keySet())).append('\n');
                    }
                    csv.append(fields.values().stream().map(value -> Objects.toString(value, ""))
                            .collect(Collectors.joining(","))).append('\n');
                }
            }
        }
    }
}
