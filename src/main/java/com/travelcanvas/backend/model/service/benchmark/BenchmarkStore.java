package com.travelcanvas.backend.model.service.benchmark;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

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

    /** CLI와 서버가 같은 디렉터리를 공유할 때 실행 접수부터 마지막 저장까지 직렬화한다. */
    Lease acquire() throws IOException {
        var lockPath = Files.createDirectories(root.resolve(".runs")).resolve("writer.lock");
        var channel = FileChannel.open(lockPath, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try {
            var lock = channel.tryLock();
            if (lock != null) {
                return new Lease(lock);
            }
        } catch (OverlappingFileLockException ignored) {
            // 같은 JVM에서 이미 접수한 실행도 다른 프로세스와 동일하게 처리한다.
        } catch (IOException ex) {
            channel.close();
            throw ex;
        }
        channel.close();
        return null;
    }

    record Lease(FileLock lock) implements AutoCloseable {
        @Override
        public void close() throws IOException {
            lock.channel().close();
        }
    }

    Run read(UUID id) throws IOException {
        var path = checkpoint(id);
        return Files.exists(path) ? json.readValue(Files.readAllBytes(path), Run.class) : null;
    }

    List<Run> history() throws IOException {
        if (!Files.isDirectory(root.resolve(".runs"))) {
            return List.of();
        }
        try (var files = Files.list(root.resolve(".runs"))) {
            return files.filter(path -> path.toString().endsWith(".json"))
                    .map(path -> json.readValue(path.toFile(), Run.class))
                    .sorted(Comparator.comparing(Run::createdAt).reversed()).toList();
        }
    }

    void save(Run run) throws IOException {
        write(checkpoint(run.runId()), json.writeValueAsString(run));
        write(root.resolve("results/" + run.runId() + ".csv"), BenchmarkCsv.render(run));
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
            Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }
}
