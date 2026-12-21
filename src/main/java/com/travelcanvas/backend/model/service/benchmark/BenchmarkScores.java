package com.travelcanvas.backend.model.service.benchmark;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import com.langfuse.client.LangfuseClient;
import com.langfuse.client.resources.commons.types.CreateScoreValue;
import com.langfuse.client.resources.commons.types.ScoreDataType;
import com.langfuse.client.resources.score.types.CreateScoreRequest;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Item;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public final class BenchmarkScores {
    private final LangfuseClient client;
    private final String base;
    private volatile String project;

    /** 프로젝트 조회 불가 시에도 로컬 결과와 traceId를 보존한다. */
    String link(String traceId) {
        if (client == null) {
            return null;
        }
        try {
            if (project == null) {
                project = client.projects().get().getData().getFirst().getId();
            }
            return base + "/project/" + project + "/traces/" + traceId;
        } catch (RuntimeException ex) {
            return null;
        }
    }

    /** 트레이스·지표 쌍의 동일 ID를 재사용해 부분 실패 후에도 중복 없이 재전송한다. */
    String publish(UUID runId, Item item) {
        if (item.scores().isEmpty()) {
            return "NOT_APPLICABLE";
        }
        if (client == null) {
            return "DISABLED";
        }
        try {
            for (String key : item.scores().stream().sorted().toList()) {
                var id = UUID.nameUUIDFromBytes((item.traceId() + "/" + key).getBytes(StandardCharsets.UTF_8));
                var value = CreateScoreValue.of(item.metrics().get(key));
                client.score().create(CreateScoreRequest.builder().name(key).value(value)
                        .traceId(item.traceId()).dataType(ScoreDataType.NUMERIC).id(id.toString())
                        .metadata(Map.of("run_id", runId.toString(), "method", item.method(),
                                "scenario_id", item.scenarioId(), "repeat", item.repeat())).build());
            }
            return "SENT";
        } catch (RuntimeException ex) {
            return "FAILED";
        }
    }
}
