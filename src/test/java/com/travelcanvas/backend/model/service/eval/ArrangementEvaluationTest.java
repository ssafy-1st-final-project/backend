package com.travelcanvas.backend.model.service.eval;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;

import com.travelcanvas.backend.config.EvaluationTracing;
import com.travelcanvas.backend.model.service.eval.ArrangementEvaluation.Options;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class ArrangementEvaluationTest {
    @TempDir Path root;
    private final EvaluationTracing trace = spy(EvaluationTracing.open(false));
    private final EvaluationVersion version = new EvaluationVersion("commit", false, "rules", "classifier");
    private Path file;
    private String sample;

    @BeforeEach
    void prepare() throws IOException {
        file = Files.createDirectories(root.resolve("datasets")).resolve("cards-smoke.json");
        sample = Files.readString(Path.of("eval/datasets/cards-smoke.json"));
        Files.writeString(file, sample);
    }

    @AfterEach
    void close() {
        trace.close();
    }

    private List<String> run(String... options) throws Exception {
        var args = new Properties();
        args.setProperty("eval.runId", "trial");
        for (var option : options) {
            var parts = option.split("=", 2);
            args.setProperty("eval." + parts[0], parts[1]);
        }
        return Files.readAllLines(new ArrangementEvaluation().run(root, Options.parse(args), version, trace));
    }

    private String cell(List<String> csv, String method, String axis, String group, String column) {
        var header = Arrays.asList(csv.getFirst().split(","));
        var matches = csv.stream().skip(1).map(line -> line.split(",", -1))
                .filter(row -> method.equals(row[header.indexOf("method")]) && axis.equals(row[header.indexOf("axis")])
                        && group.equals(row[header.indexOf("location")])).toList();
        assertThat(matches).hasSize(1);
        return matches.getFirst()[header.indexOf(column)];
    }

    @Test
    void separatesWrongRegionFromMissingThemeEvidence() throws Exception {
        var csv = run("scenarios=gallery-day");
        assertThat(csv).hasSize(13);
        assertThat(String.join("\n", csv)).doesNotContain("산책", "제주시", "국밥", "미술관");
        assertThat(cell(csv, "G0", "REGION", "ALL", "assignment_accuracy")).isEqualTo(String.valueOf(2.0 / 3));
        assertThat(cell(csv, "G0", "REGION", "ALL", "unclassified_precision")).isEqualTo(String.valueOf(2.0 / 3));
        assertThat(cell(csv, "G0", "REGION", "ALL", "coverage")).isEqualTo("0.4");
        assertThat(cell(csv, "G0", "REGION", "ALL", "wrong")).isEqualTo("0");
        assertThat(cell(csv, "G1", "REGION", "ALL", "wrong_group_rate")).isEqualTo("0.2");
        assertThat(cell(csv, "G1", "REGION", "LOCATED", "correct")).isEqualTo("2");
        assertThat(cell(csv, "G1", "REGION", "UNLOCATED", "wrong")).isEqualTo("1");
        assertThat(cell(csv, "G1", "THEME", "ALL", "wrong")).isEqualTo("0");
        assertThat(cell(csv, "G1", "THEME", "UNLOCATED", "unsupported_evidence_rate")).isEqualTo("0.5");
        assertThat(cell(csv, "G1", "THEME", "LOCATED", "coverage")).isEqualTo("1.0");
        assertThat(cell(csv, "G1", "THEME", "ALL", "prompt_hash")).hasSize(64);
        var id = cell(csv, "G1", "REGION", "ALL", "trace_id");
        verify(trace).score(id, "region_wrong_group_rate", 0.2);
        verify(trace, times(6)).score(eq(id), anyString(), anyDouble());
    }

    @Test
    void countsOnlyActualModelProposalsAndLeavesUndefinedRatesBlank() throws Exception {
        var csv = run("scenarios=category-only", "methods=G1");
        assertThat(cell(csv, "G1", "REGION", "ALL", "model")).isEqualTo("NONE");
        assertThat(cell(csv, "G1", "REGION", "ALL", "assignment_accuracy")).isEmpty();
        assertThat(cell(csv, "G1", "THEME", "ALL", "unsupported_evidence_rate")).isEmpty();
        assertThat(cell(csv, "G1", "THEME", "LOCATED", "coverage")).isEmpty();
    }

    @Test
    void runsRulesWithoutFixtureAndProtectsPublishedOutput() throws Exception {
        Files.writeString(file, """
                {"dataOrigin":"TEAM_SYNTHETIC","scenarios":[{"id":"single",
                "cards":[{"cardId":1,"category":"기타","nameDesc":"%s"}],
                "answers":[{"cardId":1,"theme":"UNCLASSIFIED","region":"UNCLASSIFIED"}]}]}
                """.formatted("🌊".repeat(500)));
        assertThatThrownBy(this::run).isInstanceOf(IllegalArgumentException.class);
        var csv = run("methods=G0", "repeat=2");
        assertThat(csv).hasSize(13);
        assertThatThrownBy(() -> run("methods=G0")).isInstanceOf(FileAlreadyExistsException.class);
        assertThat(Files.readAllLines(root.resolve("results/trial.csv"))).isEqualTo(csv);
    }

    @Test
    void rejectsInvalidDataBeforePublishingAnyScores() throws Exception {
        for (String broken : List.of(sample.replace("\"TEAM_SYNTHETIC\"", "2"),
                sample.replace("TEAM_SYNTHETIC", "EXTERNAL_AUTHOR"), sample.replace("성산 산책", "가".repeat(501)),
                sample.replace("\"cardId\": 11", "\"cardId\": 12"), sample.replace("\"cardId\": 11", "\"cardId\": 1.2"),
                sample.replace("\"region\": \"동부\"", "\"region\": \"동쪽\""),
                sample.replace("\"region\": \"남부\",", ""), sample.replace("category-only", "gallery-day"),
                sample.replace("\"cardId\": 15, \"region\"", "\"cardId\": 10, \"region\""),
                sample.replace("\"key\": \"맛집\"", "\"key\": \"오류\""),
                sample.replace("\"cardId\": 13, \"axis\"", "\"cardId\": 11, \"axis\""),
                sample.replace("\"cardId\": 14, \"axis\"", "\"cardId\": 13, \"axis\""),
                sample.replace("\"sourceSpan\": \"국밥\"", "\"sourceSpan\": false"))) {
            assertThat(broken).isNotEqualTo(sample);
            Files.writeString(file, broken);
            assertThatThrownBy(this::run).isInstanceOf(IllegalArgumentException.class);
        }
        verify(trace, never()).score(anyString(), anyString(), anyDouble());
        assertThat(root.resolve("results/trial.csv")).doesNotExist();
        assertThat(root.resolve("results/trial.csv.tmp")).doesNotExist();
    }

    @Test
    void limitsExecutionToExplicitDevInputs() {
        for (var option : List.of("purpose=HOLDOUT_FINAL", "replay=other", "methods=G1,G1", "methods=A1",
                "repeat=0", "runId=../bad", "dataset=../bad", "scenarios=absent")) {
            assertThatThrownBy(() -> run(option)).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
