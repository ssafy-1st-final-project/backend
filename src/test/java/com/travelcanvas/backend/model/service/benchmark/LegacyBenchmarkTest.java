package com.travelcanvas.backend.model.service.benchmark;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class LegacyBenchmarkTest {
    // 삭제 전 archive/pre-prompt-comparison에서 dev01을 FIXED로 실행한 사본이다.
    private static final UUID ID = UUID.fromString("9248bf18-d702-4cd4-8d78-201a79954a95");
    private static final Path SOURCE = Path.of("src/test/resources/legacy-benchmark");

    @Test
    void readsOriginalCheckpointCsvAndInterpretation(@TempDir Path directory) throws IOException {
        var store = new BenchmarkStore(directory.toString(), JsonMapper.builder().build());
        Files.copy(SOURCE.resolve("run.json"), Files.createDirectories(directory.resolve(".runs"))
                .resolve(ID + ".json"));
        var csv = Files.copy(SOURCE.resolve("run.csv"), Files.createDirectories(directory.resolve("results"))
                .resolve(ID + ".csv"));
        Files.copy(SOURCE.resolve("interpretation.json"),
                Files.createDirectories(directory.resolve("interpretations/" + ID)).resolve("dev01-1.json"));

        var run = store.read(ID);
        assertThat(store.history()).containsExactly(run);
        assertThat(run.items()).hasSize(6);
        assertThat(run.cost()).isZero();
        var item = run.items().getLast();
        assertThat(item.method()).isEqualTo("A2");
        assertThat(store.interpretation(ID, item)).contains(item.interpretationTraceId());
        assertThat(Files.readString(csv)).contains(ID.toString(), item.traceId());
    }
}
