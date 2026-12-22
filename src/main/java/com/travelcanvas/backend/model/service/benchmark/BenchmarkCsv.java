package com.travelcanvas.backend.model.service.benchmark;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Run;

public final class BenchmarkCsv {
    private BenchmarkCsv() {
    }

    /** 저장과 다운로드가 같은 열 순서와 결측값 표기를 사용한다. */
    public static String render(Run run) {
        var keys = new TreeSet<String>();
        run.items().forEach(item -> keys.addAll(item.metrics().keySet()));
        var result = new StringBuilder("run_id,run_purpose,mode,replay_of,git_commit,method_hash,standards_hash,")
                .append("scenario_id,dataset_hash,method,repeat,status,reason,provider,model,prompt_hash,")
                .append("input_tokens,output_tokens,cost,unit,latency_ms,trace_id,interpretation_trace_id,")
                .append("schedule_hash,phases,score_status,score_names,prompt_name,prompt_version,prompt_source,")
                .append("requested_version,input_hash,answer_hash,settings_hash,validator_hash,solver_hash,scorer_hash");
        keys.forEach(key -> result.append(',').append(key));
        result.append('\n');
        for (var row : run.items()) {
            var values = new ArrayList<Object>();
            Collections.addAll(values, run.runId(), "DEV", run.mode(), run.replayOf(), run.gitCommit(),
                    run.methodHash(), run.standardsHash(), row.scenarioId(), row.datasetHash(), row.method(),
                    row.repeat(), row.status(), row.reason(), run.provider(), row.model(), row.promptHash(),
                    row.inputTokens(), row.outputTokens(), row.cost(), run.unit(), row.latencyMs(), row.traceId(),
                    row.interpretationTraceId(), row.scheduleHash(), row.phases(), row.scoreStatus(),
                    String.join("|", new TreeSet<>(row.scores())), run.promptName(), run.promptVersion(),
                    run.promptSource(), run.requestedVersion(), row.inputHash(), row.answerHash(), run.settingsHash(),
                    run.validatorHash(), run.solverHash(), run.scorerHash());
            keys.forEach(key -> values.add(row.metrics().get(key)));
            result.append(values.stream().map(BenchmarkCsv::cell).collect(Collectors.joining(","))).append('\n');
        }
        return result.toString();
    }

    /** 이 실행기가 쓰는 앞 9열은 ID·구분값·해시로만 구성된다. 미실행 행에는 데이터 해시가 없다. */
    static boolean covers(List<String> csv, UUID id, List<String> scenarios) {
        if (csv.isEmpty() || !csv.getFirst().startsWith("run_id,run_purpose,mode,replay_of,git_commit,"
                + "method_hash,standards_hash,scenario_id,dataset_hash,")) {
            return false;
        }
        var available = new HashSet<String>();
        for (var row : csv.subList(1, csv.size())) {
            var fields = row.split(",", 10);
            if (fields.length != 10 || !fields[0].equals(cell(id)) || !fields[1].equals(cell("DEV"))) {
                return false;
            }
            if (!fields[8].isEmpty()) {
                available.add(fields[7]);
            }
        }
        return scenarios.stream().map(BenchmarkCsv::cell).allMatch(available::contains);
    }

    private static String cell(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof Number) {
            return value.toString();
        }
        return "\"" + value.toString().replace("\"", "\"\"") + "\"";
    }
}
