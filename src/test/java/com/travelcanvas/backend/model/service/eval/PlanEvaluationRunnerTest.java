package com.travelcanvas.backend.model.service.eval;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import com.travelcanvas.backend.config.EvaluationTracing;
import com.travelcanvas.backend.model.service.eval.PlanEvaluation.Options;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

class PlanEvaluationRunnerTest {
    private final EvaluationVersion revision = new EvaluationVersion("abc", true, "standards", "solver");
    private final EvaluationTracing tracing = spy(EvaluationTracing.open(false));
    private final PlanEvaluationRunner runner = new PlanEvaluationRunner(tracing);
    @TempDir
    Path root;
    private Path dataset;

    @BeforeEach
    void prepare() throws IOException {
        dataset = Files.createDirectory(root.resolve("datasets")).resolve("plan-smoke.json");
        Files.copy(Path.of("eval/datasets/plan-smoke.json"), dataset);
    }

    @AfterEach
    void close() {
        tracing.close();
    }

    @Test
    void scoresTheSameTripsWithAndWithoutInterpretation() throws IOException {
        var rows = run("first");
        assertThat(rows).hasSize(4);
        assertThat(rows).extracting(row -> row.get("trace_id")).doesNotHaveDuplicates();
        for (var row : rows) {
            assertThat(row).containsEntry("execution_mode", "FIXED").containsEntry("run_purpose", "DEV")
                    .containsEntry("git_commit", "abc").containsEntry("git_dirty", "true")
                    .containsEntry("standards_hash", "standards").containsEntry("method_hash", "solver")
                    .containsEntry("cost_usd", "0").containsEntry("feasible", "true");
            assertThat(row.get("schedule_hash")).matches("[0-9a-f]{64}");
            assertThat(row.get("trace_id")).matches("[0-9a-f]{32}");
        }
        assertThat(rows.getFirst()).containsEntry("method", "A0").containsEntry("model", "NONE")
                .containsEntry("visited", "1").containsEntry("travel_minutes", "30")
                .containsEntry("travel_ratio", "").containsEntry("condition_satisfaction", "");
        assertThat(rows.get(1)).containsEntry("method", "A2").containsEntry("visited", "0")
                .containsEntry("excluded", "2").containsEntry("correct_reasons", "2")
                .containsEntry("travel_minutes", "0").containsEntry("condition_satisfaction", "0.0");
        assertThat(rows.get(3)).containsEntry("method", "A2").containsEntry("condition_satisfaction", "1.0")
                .containsEntry("exclusion_accuracy", "").containsEntry("travel_ratio", "1.0");
        assertThat(rows.get(3).get("prompt_hash")).matches("[0-9a-f]{64}");
        assertThat(Files.readString(archive("first"))).contains("DURATION", "WEATHER")
                .doesNotContain("sourceSpan", "전망대", "2시간", "맑은 날", "nameDesc", "placeName");
        assertThat(Files.readString(root.resolve("results/first.csv"))).doesNotContain("2시간", "맑은 날", "NaN");
    }

    @Test
    void sendsInterpretationScoreOnlyForTheTraceThatInterpretedTheCards() throws IOException {
        var original = run("source", "methods=A2", "scenarios=clear-day").getFirst();
        var replay = run("reuse", "methods=A2", "scenarios=clear-day", "replay=source").getFirst();

        verify(tracing).score(original.get("trace_id"), "unsupported_evidence_rate", 0.0);
        String id = replay.get("trace_id");
        verify(tracing, never()).score(eq(id), eq("unsupported_evidence_rate"), anyDouble());
        verify(tracing).score(id, "feasible", 1.0);
        verify(tracing).score(id, "condition_satisfaction", 1.0);
        assertThat(replay).containsEntry("replay_of", "source").containsEntry("unsupported_evidence_rate", "0.0");
    }

    @Test
    void replaysOnlyMatchingSamplesWithoutInterpretingAgain() throws IOException {
        var before = run("before", "methods=A2", "repeat=2", "scenarios=clear-day");
        var after = run("after", "methods=A2", "repeat=2", "scenarios=clear-day", "replay=before");
        assertThat(after).extracting(row -> row.get("repetition")).containsExactly("1", "2");
        for (var row : after) {
            assertThat(row).containsEntry("replay_of", "before").containsEntry("interpret_ms", "0")
                    .containsEntry("schedule_hash", before.getFirst().get("schedule_hash"));
        }
        assertThatThrownBy(() -> run("missing", "replay=before")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> run("missing-repeat", "scenarios=clear-day", "repeat=3", "replay=before"))
                .isInstanceOf(IllegalArgumentException.class);
        Files.writeString(dataset, Files.readString(dataset).replace("가상 체험장", "다른 장소"));
        assertThatThrownBy(() -> run("changed", "replay=before", "scenarios=clear-day"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(root.resolve("results/changed.csv")).doesNotExist();
    }

    @Test
    void rejectsEditedInterpretationsEvenWhenTheDatasetIsUnchanged() throws IOException {
        run("original", "methods=A2");
        var path = archive("original");
        Files.writeString(path, Files.readString(path).replace("CLEAR", "RAIN"));
        assertThatThrownBy(() -> run("edited", "replay=original"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("CSV");
        assertThat(root.resolve("results/edited.csv")).doesNotExist();
    }

    @Test
    void recordsConflictWithoutInventingAnItinerary() throws IOException {
        String source = Files.readString(dataset).replace("맑은 날에만 갈래", "맑은 날 또는 비 오는 날");
        String second = """
                {"type":"WEATHER","cardId":201,"params":{"weather":"RAIN"},"sourceSpan":"비 오는 날"}""";
        Files.writeString(dataset, source.replace("\"맑은 날\"}", "\"맑은 날\"}," + second));
        var rows = run("conflict", "scenarios=clear-day", "methods=A2,A0");
        assertThat(rows.getFirst()).containsEntry("status", "CONFLICT").containsEntry("conflict_ids", "1|2")
                .containsEntry("feasible", "false").containsEntry("condition_satisfaction", "")
                .containsEntry("schedule_hash", "").containsEntry("visited", "");
        assertThat(rows.getLast()).containsEntry("status", "OK");
    }

    @Test
    void rejectedEvidenceDoesNotBecomeAnExplicitStay() throws IOException {
        Files.writeString(dataset, Files.readString(dataset).replace("\"2시간\"", "\"없는 근거\""));
        var rows = run("evidence", "scenarios=short-morning", "methods=A2");
        assertThat(rows.getFirst()).containsEntry("conditions", "0").containsEntry("condition_satisfaction", "")
                .containsEntry("unsupported_evidence_rate", "1.0").containsEntry("visited", "1");
    }

    @Test
    void invalidResponseLeavesNoPartialFilesAndDoesNotAffectBaseline() throws IOException {
        Files.writeString(dataset, Files.readString(dataset).replace("\"WEATHER\"", "\"BAD_TYPE\""));
        assertThatThrownBy(() -> run("retry")).isInstanceOf(IllegalArgumentException.class);
        assertThat(root.resolve("results")).isEmptyDirectory();
        assertThat(archive("retry")).doesNotExist();
        assertThat(run("retry", "methods=A0")).hasSize(2);
        assertThat(archive("retry")).doesNotExist();
        assertThatThrownBy(() -> run("retry")).isInstanceOf(FileAlreadyExistsException.class);
    }

    @Test
    void reservesRunIdAcrossMethodsAndKeepsExistingFilesOnPublishFailure() throws IOException {
        var result = root.resolve("results/race.csv");
        try (var files = new EvaluationFiles(root, "race")) {
            assertThatThrownBy(() -> new EvaluationFiles(root, "race")).isInstanceOf(FileAlreadyExistsException.class);
            Files.writeString(result, "existing");
            assertThatThrownBy(() -> files.publish("{}", "new"))
                    .isInstanceOf(FileAlreadyExistsException.class);
        }
        assertThat(Files.readString(result)).isEqualTo("existing");
        assertThat(archive("race").getParent()).doesNotExist();
        assertThat(root.resolve("results/race.csv.tmp")).doesNotExist();
    }

    @Test
    void rejectsInvalidOptionsAndNonSyntheticOrAmbiguousData() throws IOException {
        for (String option : List.of("methods=A0,A0", "methods=A1", "scenarios=none", "dataset=../test",
                "scenarios==FORMULA", "purpose=HOLDOUT_FINAL", "repeat=0")) {
            assertThatThrownBy(() -> run("test", option)).isInstanceOf(IllegalArgumentException.class);
        }
        String input = Files.readString(dataset);
        for (String invalid : List.of(input.replace("TEAM_SYNTHETIC", "REAL_USER"),
                input.replace("short-morning", "clear-day"), input.replace("\"id\":", "\"id\":\"dup\",\"id\":"))) {
            Files.writeString(dataset, invalid);
            assertThatThrownBy(() -> run("test")).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(root.resolve("results/test.csv")).doesNotExist();
    }

    private Path archive(String id) {
        return root.resolve("interpretations").resolve(id).resolve("conditions.json");
    }

    private List<Map<String, String>> run(String id, String... args) throws IOException {
        var properties = new Properties();
        properties.setProperty("eval.runId", id);
        for (String arg : args) {
            var pair = arg.split("=", 2);
            properties.setProperty("eval." + pair[0], pair[1]);
        }
        var path = runner.run(root, Options.parse(properties), revision);
        var lines = Files.readAllLines(path);
        var header = lines.getFirst().split(",");
        var rows = new ArrayList<Map<String, String>>();
        for (var line : lines.subList(1, lines.size())) {
            String[] fields = line.split(",", -1);
            assertThat(fields).hasSameSizeAs(header);
            var row = new HashMap<String, String>();
            for (int i = 0; i < fields.length; i++) {
                row.put(header[i], fields[i]);
            }
            rows.add(row);
        }
        return rows;
    }
}
