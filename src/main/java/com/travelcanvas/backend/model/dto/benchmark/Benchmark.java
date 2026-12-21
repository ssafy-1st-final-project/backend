package com.travelcanvas.backend.model.dto.benchmark;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;

public final class Benchmark {
    private Benchmark() {
    }

    @Builder
    public record Request(UUID requestId, List<String> scenarioIds, List<String> methods,
                          @Schema(allowableValues = {"FIXED", "LIVE"}) String mode,
                          String provider, BigDecimal estimatedCost) {
    }

    @Builder
    public record Scenario(String id, String title) {
    }

    @Builder
    public record Catalog(List<Scenario> scenarios, List<String> methods, String provider, String model,
                          String unit, BigDecimal remaining, boolean liveEnabled, Map<String, BigDecimal> estimates) {
    }

    @Builder
    public record History(List<Run> items) {
    }

    @Builder(toBuilder = true)
    public record Run(UUID runId, String mode, String provider, String unit, Instant createdAt, String status,
                      String reason, BigDecimal estimatedCost, BigDecimal cost, List<Item> items,
                      String gitCommit, String methodHash, String standardsHash, UUID replayOf,
                      Map<String, Map<String, Double>> summary) {
    }

    @Builder(toBuilder = true)
    public record Item(String scenarioId, String method, int repeat, String status, String reason, BigDecimal cost,
                       long latencyMs, String traceId, String traceUrl, Map<String, Double> metrics,
                       Set<String> scores, String model, String promptHash, int inputTokens, int outputTokens,
                       String datasetHash, String scheduleHash, String phases, String interpretationTraceId,
                       String scoreStatus) {
    }
}
