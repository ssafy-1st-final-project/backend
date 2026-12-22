package com.travelcanvas.backend.model.service.eval;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIOException;

class EvaluationVersionTest {
    private static final String MAIN = "src/main/java/com/travelcanvas/backend/model/service/";
    private static final String TEST = "src/test/java/com/travelcanvas/backend/model/service/";

    @TempDir
    Path project;

    @Test
    void sortsRelativePathsAndNormalizesLineEndingsAcrossCheckouts() throws IOException {
        write("one/z.json", "제주\r\n");
        write("one/a/rules.json", "기준\r\n");
        write("two/a/rules.json", "기준\n");
        write("two/z.json", "제주\n");

        String manifest = EvaluationVersion.hash("기준\n") + "  a/rules.json\n"
                + EvaluationVersion.hash("제주\n") + "  z.json\n";
        String expected = EvaluationVersion.hash(manifest);
        assertThat(EvaluationVersion.standardsHash(project.resolve("one"))).isEqualTo(expected);
        assertThat(EvaluationVersion.standardsHash(project.resolve("two"))).isEqualTo(expected);
    }

    @Test
    void tracksPlanningAndScoringSeparatelyFromStandardsAndTests() throws IOException {
        var sources = List.of("pom.xml", MAIN + "constraint/CategoryRules.java", MAIN + "planner/A0Planner.java",
                MAIN + "planner/ItineraryPlanner.java", MAIN + "itinerary/VisitRuleMapper.java",
                MAIN + "eval/PlanScorer.java", TEST + "constraint/FixedInterpretation.java",
                TEST + "eval/PlanScenario.java", TEST + "eval/PlanEvaluationRunner.java",
                MAIN + "eval/ConditionSatisfaction.java", TEST + "eval/PlanEvaluationCsv.java");
        for (String source : sources) {
            write(source, "기본\n");
        }
        write("eval/standards/rules.json", "{}");
        var standards = project.resolve("eval/standards");
        String before = EvaluationVersion.standardsHash(standards);
        String method = EvaluationVersion.methodHash(project);

        for (String source : sources) {
            write(source, "변경\n");
            assertThat(EvaluationVersion.methodHash(project)).as(source).isNotEqualTo(method);
            write(source, "기본\r\n");
        }
        assertThat(EvaluationVersion.standardsHash(standards)).isEqualTo(before);
        write("eval/standards/rules.json", "{\"version\":2}");
        write(MAIN + "planner/A0Planner.java.bak", "편집기 백업");
        write(TEST + "eval/PlanScorerTest.java", "테스트");
        assertThat(EvaluationVersion.standardsHash(standards)).isNotEqualTo(before);
        assertThat(EvaluationVersion.methodHash(project)).isEqualTo(method);
    }

    @Test
    void rejectsEmptyStandardsAndMissingSources() {
        assertThatIOException().isThrownBy(() -> EvaluationVersion.standardsHash(project));
        assertThatIOException().isThrownBy(() -> EvaluationVersion.methodHash(project));
    }

    private void write(String relative, String content) throws IOException {
        var path = project.resolve(relative);
        Files.createDirectories(path.getParent());
        Files.writeString(path, content);
    }
}
