package com.travelcanvas.backend.model.service.eval;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.travelcanvas.backend.model.service.constraint.FixedInterpretation;
import com.travelcanvas.backend.model.service.eval.PlanEvaluation.Options;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** CSV를 마지막에 공개한다. 같은 실행 ID를 A0 단독과 A2가 동시에 차지할 수 없다. */
final class EvaluationFiles implements AutoCloseable {
    record Key(String scenarioId, int repetition) {
        Key {
            Options.checkId(scenarioId);
            if (repetition < 1) {
                throw new IllegalArgumentException("반복 번호는 1부터 시작합니다.");
            }
        }
    }

    record Sample(Key key, FixedInterpretation interpretation) {
    }

    private record Archive(String runId, String datasetHash, List<Sample> samples) {
    }

    private final Path result;
    private final Path pending;
    private final Path snapshots;
    private final String runId;
    private boolean published;

    EvaluationFiles(Path root, String runId) throws IOException {
        this.runId = runId;
        result = root.resolve("results").resolve(runId + ".csv");
        pending = result.resolveSibling(runId + ".csv.tmp");
        snapshots = root.resolve("interpretations").resolve(runId);
        Files.createDirectories(result.getParent());
        Files.createFile(pending);
        if (Files.exists(result) || Files.exists(snapshots)) {
            close();
            throw new FileAlreadyExistsException("이미 사용한 평가 실행 ID입니다.");
        }
    }

    /** 실행 ID, 데이터셋, 시나리오와 반복 번호가 모두 일치한 해석만 사용한다. */
    static Map<Key, FixedInterpretation> read(JsonMapper json, Path root, String runId, String datasetHash)
            throws IOException {
        var csv = root.resolve("results").resolve(runId + ".csv");
        if (!Files.isRegularFile(csv)) {
            throw new IllegalArgumentException("완료한 실행의 해석만 재생할 수 있습니다.");
        }
        var path = root.resolve("interpretations").resolve(runId).resolve("conditions.json");
        String content = Files.readString(path);
        PlanEvaluationCsv.verifyArchive(Files.readAllLines(csv), runId, EvaluationVersion.hash(content));
        var saved = new HashMap<Key, FixedInterpretation>();
        try {
            var archive = json.treeToValue(json.readTree(content), Archive.class);
            if (archive == null || !runId.equals(archive.runId()) || !datasetHash.equals(archive.datasetHash())
                    || archive.samples() == null) {
                throw new IllegalArgumentException("저장한 해석의 실행 ID 또는 데이터셋이 다릅니다.");
            }
            for (var sample : archive.samples()) {
                if (sample == null || sample.key() == null || sample.interpretation() == null
                        || saved.put(sample.key(), sample.interpretation()) != null) {
                    throw new IllegalArgumentException("저장한 해석에 누락 또는 중복이 있습니다.");
                }
            }
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("저장한 해석의 JSON 형식을 확인하세요.");
        }
        return saved;
    }

    String archive(JsonMapper json, String datasetHash, List<Sample> samples) {
        return samples.isEmpty() ? null : json.writerWithDefaultPrettyPrinter()
                .writeValueAsString(new Archive(runId, datasetHash, samples));
    }

    Path publish(String archive, String csv) throws IOException {
        Files.writeString(pending, csv);
        if (archive == null) {
            return publishCsv();
        }
        Files.createDirectories(snapshots.getParent());
        Files.createDirectory(snapshots);
        var file = snapshots.resolve("conditions.json");
        try {
            Files.writeString(file, archive);
            return publishCsv();
        } catch (IOException ex) {
            Files.deleteIfExists(file);
            Files.deleteIfExists(snapshots);
            throw ex;
        }
    }

    private Path publishCsv() throws IOException {
        Files.move(pending, result);
        published = true;
        return result;
    }

    @Override
    public void close() throws IOException {
        if (!published) {
            Files.deleteIfExists(pending);
        }
    }
}
