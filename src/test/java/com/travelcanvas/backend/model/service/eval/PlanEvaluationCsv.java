package com.travelcanvas.backend.model.service.eval;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.travelcanvas.backend.config.EvaluationTracing;
import com.travelcanvas.backend.model.service.constraint.FixedInterpretation;
import com.travelcanvas.backend.model.service.eval.EvaluationFiles.Key;
import com.travelcanvas.backend.model.service.eval.PlanEvaluation.Method;
import com.travelcanvas.backend.model.service.eval.PlanEvaluation.Options;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
final class PlanEvaluationCsv {
    record Result(long planMs, PlanScorer.Evaluation evaluation, String scheduleHash, List<Long> conflictIds,
                  int satisfied) {
    }

    record Row(Key key, Method method, String traceId, FixedInterpretation interpretation,
               boolean interpretedHere, long interpretMs, Result result) {
        boolean feasible() {
            return result.evaluation() != null && result.evaluation().feasible();
        }

        Double satisfaction() {
            return interpretation == null || result.evaluation() == null ? null
                    : ratio(result.satisfied(), interpretation.conditions().size());
        }

        Double unsupportedEvidence() {
            return interpretation == null ? null : ratio(interpretation.rejectedEvidence(), interpretation.proposed());
        }

        void sendScores(EvaluationTracing tracing) {
            tracing.score(traceId, "feasible", feasible() ? 1 : 0);
            if (satisfaction() != null) {
                tracing.score(traceId, "condition_satisfaction", satisfaction());
            }
            // 해석 품질은 조건을 처음 추출한 트레이스에서만 집계한다.
            if (interpretedHere && unsupportedEvidence() != null) {
                tracing.score(traceId, "unsupported_evidence_rate", unsupportedEvidence());
            }
        }
    }

    private final Options options;
    private final EvaluationVersion version;
    private final String datasetHash;
    private final String archiveHash;

    /** 처음 두 열은 쉼표를 허용하지 않는 실행 ID와 해석 JSON 해시로 고정한다. */
    static void verifyArchive(List<String> lines, String runId, String archiveHash) {
        String prefix = runId + "," + archiveHash + ",";
        if (lines.size() < 2 || !lines.getFirst().startsWith("run_id,interpretations_hash,")
                || lines.stream().skip(1).anyMatch(line -> !line.startsWith(prefix))) {
            throw new IllegalArgumentException("해석 JSON이 원본 실행 CSV와 일치하지 않습니다.");
        }
    }

    String render(List<Row> rows) {
        var minimum = rows.stream().filter(Row::feasible).collect(Collectors.toMap(
                Row::key, row -> row.result().evaluation().travelMinutes(), Math::min));
        var content = new StringBuilder();
        for (var row : rows) {
            var fields = fields(row, minimum.getOrDefault(row.key(), 0L));
            if (content.isEmpty()) {
                content.append(String.join(",", fields.keySet())).append('\n');
            }
            content.append(fields.values().stream().map(PlanEvaluationCsv::cell).collect(Collectors.joining(",")))
                    .append('\n');
        }
        return content.toString();
    }

    /** 원문을 저장하지 않는다. 측정할 수 없거나 분모가 0인 값은 빈칸으로 둔다. */
    private Map<String, Object> fields(Row row, long minimum) {
        var values = new LinkedHashMap<String, Object>();
        var interpretation = row.interpretation();
        var result = row.result();
        var evaluation = result.evaluation();
        values.put("run_id", options.runId());
        values.put("interpretations_hash", archiveHash);
        values.put("run_purpose", options.purpose());
        values.put("execution_mode", "FIXED");
        values.put("replay_of", interpretation == null ? null : options.replay());
        values.put("git_commit", version.commit());
        values.put("git_dirty", version.dirty());
        values.put("standards_hash", version.standardsHash());
        values.put("method_hash", version.methodHash());
        values.put("dataset", options.dataset());
        values.put("dataset_hash", datasetHash);
        values.put("scenario_id", row.key().scenarioId());
        values.put("repetition", row.key().repetition());
        values.put("method", row.method());
        values.put("model", interpretation == null ? "NONE" : interpretation.model());
        values.put("prompt_hash", interpretation == null ? null : interpretation.promptHash());
        values.put("trace_id", row.traceId());
        values.put("cost_usd", 0);
        values.put("interpret_ms", row.interpretMs());
        values.put("plan_ms", result.planMs());
        values.put("total_ms", row.interpretMs() + result.planMs());
        values.put("schedule_hash", result.scheduleHash());
        values.put("status", evaluation == null ? "CONFLICT" : "OK");
        values.put("conflict_ids", result.conflictIds().stream().map(String::valueOf).collect(Collectors.joining("|")));
        values.put("feasible", row.feasible());
        values.put("violation_count", evaluation == null ? null : evaluation.findings().size());
        values.put("visited", evaluation == null ? null : evaluation.visited());
        values.put("excluded", evaluation == null ? null : evaluation.excluded());
        values.put("correct_reasons", evaluation == null ? null : evaluation.correctReasons());
        values.put("exclusion_accuracy", evaluation == null ? null
                : ratio(evaluation.correctReasons(), evaluation.excluded()));
        values.put("proposed", interpretation == null ? null : interpretation.proposed());
        values.put("rejected_evidence", interpretation == null ? null : interpretation.rejectedEvidence());
        values.put("unsupported_evidence_rate", row.unsupportedEvidence());
        values.put("conditions", interpretation == null ? null : interpretation.conditions().size());
        values.put("satisfied", interpretation == null || evaluation == null ? null : result.satisfied());
        values.put("condition_satisfaction", row.satisfaction());
        values.put("travel_minutes", evaluation == null ? null : evaluation.travelMinutes());
        values.put("travel_ratio", row.feasible() ? ratio(evaluation.travelMinutes(), minimum) : null);
        values.put("hard", evaluation == null ? null : evaluation.score().hard());
        values.put("medium", evaluation == null ? null : evaluation.score().medium());
        values.put("soft", evaluation == null ? null : evaluation.score().soft());
        return values;
    }

    private static Double ratio(long count, long total) {
        return total == 0 ? null : (double) count / total;
    }

    private static String cell(Object value) {
        String text = value == null ? "" : value.toString();
        if (text.contains(",") || text.contains("\"") || text.contains("\n") || text.contains("\r")) {
            return "\"" + text.replace("\"", "\"\"") + "\"";
        }
        return text;
    }
}
