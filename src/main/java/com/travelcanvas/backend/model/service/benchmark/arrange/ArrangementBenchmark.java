package com.travelcanvas.backend.model.service.benchmark.arrange;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;

import com.travelcanvas.backend.model.service.arrange.ArrangementClassifier;
import com.travelcanvas.backend.model.service.arrange.ArrangementClassifier.Proposal;
import com.travelcanvas.backend.model.service.arrange.JejuRules;
import com.travelcanvas.backend.model.service.arrange.JejuRules.Labels;
import com.travelcanvas.backend.model.service.benchmark.BenchmarkResult;
import com.travelcanvas.backend.model.service.benchmark.DevDataset;
import com.travelcanvas.backend.model.service.benchmark.DevScenario;
import com.travelcanvas.backend.model.service.tracing.AiTracing.Trace;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class ArrangementBenchmark {
    private final JejuRules rules;
    private final ArrangementClassifier classifier;
    private final DevDataset dataset;

    /** 카드 배치나 보드 저장 없이 서비스의 규칙·미확정 축 분류·검증을 그대로 실행한다. */
    public BenchmarkResult evaluate(DevScenario scenario, String method, boolean live, Trace trace) {
        var proposals = new ConcurrentLinkedQueue<Proposal>();
        Map<Long, Labels> labels;
        long start = System.nanoTime();
        trace.count("card_count", scenario.cards().size());
        if ("G0".equals(method)) {
            labels = new LinkedHashMap<>();
            try (var step = trace.step("rules")) {
                scenario.cards().forEach(card -> labels.put(card.cardId(), rules.classify(card)));
            }
        } else if ("G1".equals(method)) {
            var result = live
                    ? classifier.classify(0, scenario.cards(), trace, proposals::add)
                    : classifier.replay(scenario.cards(), trace, scenario.fixedArrangement().toString(),
                            proposals::add);
            if (result.reason() != null) {
                // 규칙 대체는 G1의 성공으로 채점하지 않는다.
                trace.outcome(result.reason());
                trace.fail();
                return new BenchmarkResult(Map.of("arrange_ms", elapsed(start)), Set.of(), result.reason());
            }
            labels = result.labels();
        } else {
            throw new IllegalArgumentException("정리 방식은 G0 또는 G1이어야 합니다.");
        }
        double elapsed = elapsed(start);
        try (var step = trace.step("score")) {
            try {
                step.count("proposed_count", proposals.size());
                step.count("rejected_evidence", proposals.stream().filter(Proposal::evidenceRejected).count());
                return ArrangementScores.calculate(scenario.cards(), labels, dataset.answers(scenario.id()).labels(),
                        "G1".equals(method), proposals, elapsed);
            } catch (RuntimeException ex) {
                step.fail();
                throw ex;
            }
        }
    }

    private double elapsed(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }
}
