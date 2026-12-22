package com.travelcanvas.backend.model.dto.benchmark;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

public final class Benchmark {
    private Benchmark() {
    }

    @Builder(toBuilder = true)
    public record Request(UUID requestId, List<String> scenarioIds,
                          @Schema(description = "LIVE에서 선택한 버전 번호", minimum = "1")
                          @JsonDeserialize(using = StrictInteger.class) Integer promptVersion,
                          @Schema(minimum = "1", maximum = "10")
                          @JsonDeserialize(using = StrictInteger.class) int repeats,
                          @Schema(allowableValues = {"FIXED", "LIVE"}) String mode,
                          String provider, BigDecimal estimatedCost) {
    }

    /** 버전과 과금 횟수는 JSON 소수나 문자열에서 묵시적으로 변환하지 않는다. */
    public static final class StrictInteger extends ValueDeserializer<Integer> {
        @Override
        public Integer deserialize(JsonParser parser, DeserializationContext context) {
            if (!parser.hasToken(JsonToken.VALUE_NUMBER_INT)) {
                return context.reportInputMismatch(Integer.class, "정수를 입력하세요.");
            }
            return parser.getIntValue();
        }
    }

    @Builder
    public record Scenario(String id, String title) {
    }

    @Builder
    public record Catalog(List<Scenario> scenarios, String promptName, Integer productionVersion,
                          Integer candidateVersion,
                          @Schema(description = "같은 프롬프트의 전체 버전 번호, 최신순") List<Integer> promptVersions,
                          String provider, String model,
                          String unit, BigDecimal remaining, boolean liveEnabled, Map<String, BigDecimal> estimates) {
    }

    @Builder
    public record History(List<Run> items) {
    }

    @Builder(toBuilder = true)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Run(UUID runId, String mode, String provider, String unit, Instant createdAt, String status,
                      String reason, BigDecimal estimatedCost, BigDecimal cost, List<Item> items,
                      String gitCommit, String methodHash, String standardsHash, UUID replayOf,
                      String promptName, Integer promptVersion, String promptHash, String promptSource,
                      String model, String settingsHash, String validatorHash, String solverHash, String scorerHash,
                      String legacyId, Integer requestedVersion) {
    }

    @Builder(toBuilder = true)
    public record Item(String scenarioId, String method, int repeat, String status, String reason, BigDecimal cost,
                       long latencyMs, String traceId, String traceUrl, Map<String, Double> metrics,
                       Set<String> scores, String model, String promptHash, int inputTokens, int outputTokens,
                       String datasetHash, String scheduleHash, String phases, String interpretationTraceId,
                       String scoreStatus, String inputHash, String answerHash, Detail detail) {
    }

    @Builder
    public record Detail(List<Card> cards, List<Rule> expected, List<Rule> extracted, List<Visit> visits) {
    }

    @Builder
    public record Card(long cardId, String nameDesc, String placeName) {
    }

    @Builder
    public record Rule(String type, long cardId, Map<String, Object> params, Boolean satisfied) {
    }

    @Builder
    public record Visit(long cardId, LocalDate date, LocalTime arriveAt, LocalTime departAt) {
    }
}
