package com.travelcanvas.backend.model.service.benchmark;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Item;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Run;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;

/** 체크포인트가 없는 DEV CSV는 조회만 한다. 추정한 버전·생성일이나 비교 가능한 상세 정보를 만들지 않는다. */
final class LegacyResults {
    private static final CSVFormat FORMAT = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).get();
    private static final List<String> EARLY = List.of("plan-fixed-01", "plan-replay-01");

    private LegacyResults() {
    }

    // 첫 두 로컬 실험은 UUID 이전의 이름이다. API 탐색용 ID만 결정적으로 부여한다.
    static UUID id(Path path) {
        var name = path.getFileName().toString().replaceFirst("\\.csv$", "");
        if (EARLY.contains(name)) {
            return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
        }
        try {
            var id = UUID.fromString(name);
            return id.toString().equals(name) ? id : null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    static Path path(Path root, UUID id) {
        for (String name : EARLY) {
            if (UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)).equals(id)) {
                return root.resolve("results/" + name + ".csv");
            }
        }
        return root.resolve("results/" + id + ".csv");
    }

    static Run read(Path root, UUID id) throws IOException {
        var csv = path(root, id);
        if (!Files.isRegularFile(csv)) {
            return null;
        }
        try (var reader = Files.newBufferedReader(csv); var parser = FORMAT.parse(reader)) {
            var items = new ArrayList<Item>();
            var run = Run.builder().runId(id);
            for (var row : parser) {
                if (!"DEV".equals(row.get("run_purpose"))
                        || !csv.getFileName().toString().equals(row.get("run_id") + ".csv")) {
                    return null;
                }
                boolean early = row.isMapped("execution_mode");
                if (items.isEmpty()) {
                    var mode = early ? (row.get("replay_of").isEmpty() ? "FIXED" : "REPLAY") : row.get("mode");
                    if (!early && !row.get("replay_of").isBlank()) {
                        run.replayOf(UUID.fromString(row.get("replay_of")));
                    }
                    if (row.isSet("prompt_version") && !row.get("prompt_version").isBlank()) {
                        run.promptVersion(Integer.valueOf(row.get("prompt_version"))).promptName(row.get("prompt_name"))
                                .promptHash(row.get("prompt_hash")).promptSource(row.get("prompt_source"))
                                .model(row.get("model"));
                    }
                    run.legacyId(row.get("run_id")).gitCommit(row.get("git_commit"))
                            .standardsHash(row.get("standards_hash")).methodHash(row.get("method_hash"))
                            .mode(mode)
                            .provider(early ? "NONE" : row.get("provider")).unit(early ? "USD" : row.get("unit"));
                }
                items.add(item(row, early));
            }
            if (items.isEmpty()) {
                return null;
            }
            // 이전 CSV의 STOPPED는 전체 중단이다. 새 예시별 건너뜀만 전체 중단에서 제외한다.
            boolean stopped = items.stream().anyMatch(i -> "STOPPED".equals(i.status())
                    && !BenchmarkService.SCENARIO_EVIDENCE_LIMIT.equals(i.reason()));
            var status = stopped ? "STOPPED"
                    : items.stream().allMatch(i -> "COMPLETED".equals(i.status())) ? "COMPLETED" : "FAILED";
            return run.items(items).status(status)
                    .cost(items.stream().map(Item::cost).reduce(BigDecimal.ZERO, BigDecimal::add)).build();
        } catch (IllegalArgumentException | UncheckedIOException invalid) {
            // 다른 형식의 CSV가 새 평가 조회나 실행을 막지 않는다. 원본 파일은 유지한다.
            return null;
        }
    }

    private static Item item(CSVRecord row, boolean early) {
        var metrics = new HashMap<String, Double>();
        for (var key : List.of("conditions", "matched_conditions", "expected_conditions", "satisfied", "reflected",
                "interpretation_f1", "condition_satisfaction", "preference_satisfaction", "violation_count",
                "achievable_conditions", "achievable_reflected", "achievable_satisfaction",
                "missing", "extra", "delivered", "rejected_evidence", "proposed")) {
            if (row.isSet(key) && !row.get(key).isBlank()) {
                metrics.put(key, Double.valueOf(row.get(key)));
            }
        }
        var status = row.get("status");
        return Item.builder().scenarioId(row.get("scenario_id")).method(row.get("method"))
                .repeat(Integer.parseInt(row.get(early ? "repetition" : "repeat")))
                .cost(new BigDecimal(row.get(early ? "cost_usd" : "cost")))
                .latencyMs(Long.parseLong(row.get(early ? "total_ms" : "latency_ms")))
                .status("OK".equals(status) ? "COMPLETED" : status).reason(early ? null : row.get("reason"))
                .interpretationTraceId(early ? null : row.get("interpretation_trace_id"))
                .model(row.get("model")).promptHash(row.get("prompt_hash")).traceId(row.get("trace_id"))
                .metrics(Map.copyOf(metrics)).scores(Set.of()).datasetHash(row.get("dataset_hash"))
                .scheduleHash(row.get("schedule_hash")).build();
    }
}
