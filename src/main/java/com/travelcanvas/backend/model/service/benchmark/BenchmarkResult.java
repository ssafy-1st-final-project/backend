package com.travelcanvas.backend.model.service.benchmark;

import java.util.Map;
import java.util.Set;

import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Detail;

/** 측정할 수 없는 값은 생략하고 별표 지표만 scores에 넣는다. */
public record BenchmarkResult(Map<String, Double> metrics, Set<String> scores, String failure,
                              String scheduleHash, Detail detail) {
    public BenchmarkResult(Map<String, Double> metrics, Set<String> scores, String failure) {
        this(metrics, scores, failure, null, null);
    }

    public BenchmarkResult {
        metrics = Map.copyOf(metrics);
        scores = Set.copyOf(scores);
        if (!metrics.keySet().containsAll(scores) || metrics.values().stream().anyMatch(v -> !Double.isFinite(v))) {
            throw new IllegalArgumentException("측정값 오류");
        }
    }
}
