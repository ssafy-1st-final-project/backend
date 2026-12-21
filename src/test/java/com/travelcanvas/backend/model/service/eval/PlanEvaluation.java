package com.travelcanvas.backend.model.service.eval;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;

import com.travelcanvas.backend.config.EvaluationTracing;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** 일반 빌드의 *Test 패턴에서 제외한다. -Dtest=PlanEvaluation으로만 결과를 남긴다. */
@Tag("eval")
class PlanEvaluation {
    enum Method { A0, A2 }
    enum Purpose { DEV, HOLDOUT_FINAL, HOLDOUT_REGRESSION }

    record Options(String runId, String dataset, Purpose purpose, List<Method> methods,
                   Set<String> scenarios, int repeat, String replay) {
        Options {
            checkId(runId);
            checkId(dataset);
            methods = List.copyOf(methods);
            scenarios = Set.copyOf(scenarios);
            scenarios.forEach(Options::checkId);
            if (purpose != Purpose.DEV) {
                throw new IllegalArgumentException("고정 응답은 DEV 시험 실행에만 사용합니다.");
            }
            if (replay != null) {
                checkId(replay);
                if (!methods.contains(Method.A2) || replay.equals(runId)) {
                    throw new IllegalArgumentException("재생은 A2가 포함된 새 실행 ID를 사용하세요.");
                }
            }
            if (repeat < 1 || methods.isEmpty() || Set.copyOf(methods).size() != methods.size()) {
                throw new IllegalArgumentException("반복 횟수는 양수이고 평가 방식은 중복 없이 한 개 이상이어야 합니다.");
            }
        }

        // 파일명과 CSV 식별자에 경로 구분자, 수식, 제어 문자가 들어가지 않게 한다.
        static void checkId(String id) {
            if (id == null || !id.matches("[a-zA-Z0-9][a-zA-Z0-9_-]{0,63}")) {
                throw new IllegalArgumentException("평가 ID는 영숫자로 시작하는 영숫자, -, _ 조합 1~64자입니다.");
            }
        }

        static Options parse(Properties properties) {
            var methods = Arrays.stream(properties.getProperty("eval.methods", "A0,A2").split(",", -1))
                    .map(String::trim).map(Method::valueOf).toList();
            String filter = properties.getProperty("eval.scenarios");
            return new Options(properties.getProperty("eval.runId", "plan-" + UUID.randomUUID()),
                    properties.getProperty("eval.dataset", "plan-smoke"),
                    Purpose.valueOf(properties.getProperty("eval.purpose", "DEV")), methods,
                    filter == null ? Set.of() : Arrays.stream(filter.split(",", -1))
                            .map(String::trim).collect(java.util.stream.Collectors.toUnmodifiableSet()),
                    Integer.parseInt(properties.getProperty("eval.repeat", "1")),
                    properties.getProperty("eval.replay"));
        }
    }

    @Test
    void run() throws IOException, InterruptedException {
        var options = Options.parse(System.getProperties());
        var root = Path.of("eval");
        var revision = EvaluationVersion.current(root, options.dataset());
        try (var tracing = EvaluationTracing.open(Boolean.getBoolean("eval.langfuse"))) {
            var result = new PlanEvaluationRunner(tracing).run(root, options, revision);
            System.out.println("Plan evaluation (FIXED) " + result);
        }
    }
}
