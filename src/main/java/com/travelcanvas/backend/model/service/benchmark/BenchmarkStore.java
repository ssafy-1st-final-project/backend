package com.travelcanvas.backend.model.service.benchmark;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.stream.Stream;

import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Item;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Run;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
final class BenchmarkStore {
    private final Path root;
    private final JsonMapper json;

    BenchmarkStore(@Value("${benchmark.directory:eval}") String directory, JsonMapper json) {
        root = Path.of(directory);
        this.json = json;
    }

    private Path writer() throws IOException {
        return Files.createDirectories(root.resolve(".runs")).toRealPath().resolve("writer.lock");
    }

    BenchmarkLease acquire() throws IOException {
        return BenchmarkLease.exclusive(writer());
    }

    /** 웹과 CLI에서 같은 GMS 모델 또는 같은 실행 ID를 동시 접수하지 않는다. */
    BenchmarkLease acquire(UUID id, String mode, String provider, String model) throws IOException {
        if ("LIVE".equals(mode) && "GMS".equals(provider)) {
            return BenchmarkLease.gms(writer(), id, model);
        }
        return acquire();
    }

    BenchmarkLease acquireRecovery(UUID id) throws IOException {
        return BenchmarkLease.recovery(writer(), id);
    }

    Run read(UUID id) throws IOException {
        var path = checkpoint(id);
        return Files.exists(path) ? json.readValue(Files.readAllBytes(path), Run.class) : null;
    }

    /** 체크포인트가 없는 초기 자료도 조회하되, 복구나 재실행으로 원본 CSV를 갱신하지 않는다. */
    Run archived(UUID id) throws IOException {
        return LegacyResults.read(root, id);
    }

    String csv(Run run) throws IOException {
        // JSON 교체 직후 프로세스가 중단돼도 현재 이력과 같은 상태를 내려준다.
        if (run.settingsHash() != null) {
            return BenchmarkCsv.render(run);
        }
        var path = LegacyResults.path(root, run.runId());
        if (!Files.isRegularFile(path)) {
            throw new NoSuchElementException();
        }
        return Files.readString(path);
    }

    List<Run> history() throws IOException {
        var runs = new ArrayList<Run>();
        try (var files = files(".runs")) {
            files.filter(path -> path.toString().endsWith(".json"))
                    .map(path -> json.readValue(path.toFile(), Run.class)).forEach(runs::add);
        }
        try (var files = files("results")) {
            for (var path : files.filter(file -> file.toString().endsWith(".csv")).toList()) {
                var id = LegacyResults.id(path);
                if (id != null && Files.notExists(checkpoint(id))) {
                    var archived = archived(id);
                    if (archived != null) {
                        runs.add(archived);
                    }
                }
            }
        }
        runs.sort(Comparator.comparing(Run::createdAt, Comparator.nullsLast(Comparator.reverseOrder())));
        return List.copyOf(runs);
    }

    private Stream<Path> files(String folder) throws IOException {
        var directory = root.resolve(folder);
        return Files.isDirectory(directory) ? Files.list(directory) : Stream.empty();
    }

    void save(Run run) throws IOException {
        write(checkpoint(run.runId()), json.writeValueAsString(run));
        write(result(run.runId()), BenchmarkCsv.render(run));
    }

    private Path result(UUID id) {
        return root.resolve("results/" + id + ".csv");
    }

    /** 새 환경에는 체크포인트 없이 CSV만 있을 수 있다. 기존 결과와 과금 요청 ID를 보존한다. */
    void checkNewRun(UUID id, UUID replay, List<String> scenarios, int repeats) throws IOException {
        if (Files.exists(LegacyResults.path(root, id)) || Files.exists(root.resolve("interpretations/" + id))) {
            throw new IllegalStateException("결과가 저장된 실행 ID입니다. 새 실행 ID를 사용하세요.");
        }
        if (replay == null) {
            return;
        }
        var original = archived(replay);
        if (original == null) {
            throw new IllegalArgumentException("원본 DEV 실행을 확인할 수 없습니다.");
        }
        for (String scenario : scenarios) {
            var available = original.items().stream().filter(item -> scenario.equals(item.scenarioId()))
                    .filter(item -> Files.isRegularFile(shared(replay, item))).map(Item::repeat).toList();
            for (int repeat = 1; repeat <= repeats; repeat++) {
                if (!available.contains(repeat)) {
                    throw new IllegalArgumentException("원본 DEV 실행에 해당 예시·반복의 해석이 없습니다.");
                }
            }
        }
    }

    private Path checkpoint(UUID id) {
        return root.resolve(".runs/" + id + ".json");
    }

    private Path shared(UUID id, Item item) {
        return root.resolve("interpretations").resolve(id.toString())
                .resolve(item.scenarioId() + "-" + item.repeat() + ".json");
    }

    String interpretation(UUID id, Item item) throws IOException {
        var path = shared(id, item);
        return Files.exists(path) ? Files.readString(path) : null;
    }

    void saveInterpretation(UUID id, Item item, String value) {
        try {
            write(shared(id, item), value);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    /** 조회 도중에도 반쪽짜리 파일은 노출하지 않는다. */
    private static void write(Path path, String content) throws IOException {
        Files.createDirectories(path.getParent());
        var tmp = Files.createTempFile(path.getParent(), "writing-", ".tmp");
        try {
            Files.writeString(tmp, content);
            replaceFile(() -> Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING));
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    @FunctionalInterface
    interface FileMove {
        void move() throws IOException;
    }

    /** Windows에서 파일이 잠깐 잠겨도 같은 임시 파일만 다시 교체한다. 모델이나 채점은 반복하지 않는다. */
    static void replaceFile(FileMove move) throws IOException {
        for (int delay = 20; ; delay *= 2) {
            try {
                move.move();
                return;
            } catch (AccessDeniedException locked) {
                if (delay > 320) {
                    throw locked;
                }
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw locked;
                }
            }
        }
    }
}
