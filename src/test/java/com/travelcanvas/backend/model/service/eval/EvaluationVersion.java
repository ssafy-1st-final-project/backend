package com.travelcanvas.backend.model.service.eval;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.TreeMap;
import java.util.function.Predicate;

/** 커밋, 로컬 변경 여부, 평가 기준 파일과 방식별 코드의 버전을 구분한다. */
record EvaluationVersion(String commit, boolean dirty, String standardsHash, String methodHash) {
    private static final String SERVICE = "java/com/travelcanvas/backend/model/service";

    static EvaluationVersion current(Path root, String dataset) throws IOException, InterruptedException {
        return capture(root, dataset, methodHash(root.toAbsolutePath().normalize().getParent()));
    }

    static EvaluationVersion forCards(Path root, String dataset) throws IOException, InterruptedException {
        var project = root.toAbsolutePath().normalize().getParent();
        var main = project.resolve("src/main").resolve(SERVICE);
        var test = project.resolve("src/test").resolve(SERVICE);
        String hash = manifestHash(project, path -> path.endsWith("pom.xml") || path.toString().endsWith(".java"),
                project.resolve("pom.xml"), main.resolve("arrange"), main.resolve("ai/AiCallRunner.java"),
                test.resolve("arrange/ArrangementReplay.java"), test.resolve("eval/ArrangementDataset.java"),
                test.resolve("eval/ArrangementMetrics.java"), test.resolve("eval/ArrangementEvaluation.java"));
        return capture(root, dataset, hash);
    }

    private static EvaluationVersion capture(Path root, String dataset, String hash)
            throws IOException, InterruptedException {
        var project = root.toAbsolutePath().normalize().getParent();
        String commit = git(project, "rev-parse", "--verify", "HEAD");
        String changes = git(project, "status", "--porcelain", "--", "src", "pom.xml",
                "eval/standards", "eval/datasets/" + dataset + ".json");
        return new EvaluationVersion(commit, !changes.isEmpty(), standardsHash(root.resolve("standards")),
                hash);
    }

    private static String git(Path project, String... args) throws IOException, InterruptedException {
        var command = new ProcessBuilder("git").directory(project.toFile());
        command.command().addAll(List.of(args));
        var process = command.redirectError(ProcessBuilder.Redirect.DISCARD).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
        if (process.waitFor() != 0) {
            throw new IOException("Backend 저장소의 Git 버전을 확인할 수 없습니다.");
        }
        return output;
    }

    static String standardsHash(Path directory) throws IOException {
        return manifestHash(directory, path -> true, directory);
    }

    /** 솔버 버전, 조건 검증·기본값, 방문 규칙 변환, 계산과 독립 채점에 쓰는 코드를 함께 추적한다. */
    static String methodHash(Path project) throws IOException {
        var main = project.resolve("src/main").resolve(SERVICE);
        var test = project.resolve("src/test").resolve(SERVICE);
        return manifestHash(project, path -> path.endsWith("pom.xml") || path.toString().endsWith(".java"),
                project.resolve("pom.xml"), main.resolve("constraint"), main.resolve("planner"),
                main.resolve("itinerary/VisitRuleMapper.java"), main.resolve("eval/PlanScorer.java"),
                test.resolve("constraint/FixedInterpretation.java"), test.resolve("eval/PlanScenario.java"),
                test.resolve("eval/PlanEvaluationRunner.java"), test.resolve("eval/ConditionSatisfaction.java"),
                test.resolve("eval/PlanEvaluationCsv.java"));
    }

    /** 상대 경로를 먼저 정규화하고 정렬해 운영체제와 파일 생성 순서에 관계없이 같은 해시를 만든다. */
    private static String manifestHash(Path base, Predicate<Path> include, Path... inputs) throws IOException {
        var paths = new TreeMap<String, Path>();
        for (var input : inputs) {
            int previousSize = paths.size();
            try (var files = Files.walk(input)) {
                files.filter(Files::isRegularFile).filter(include)
                        .forEach(path -> paths.put(base.relativize(path).toString().replace('\\', '/'), path));
            }
            if (paths.size() == previousSize) {
                throw new IOException("평가 기준 파일이 없습니다. " + base.relativize(input));
            }
        }
        var manifest = new StringBuilder();
        for (var entry : paths.entrySet()) {
            manifest.append(hash(Files.readString(entry.getValue()))).append("  ").append(entry.getKey()).append('\n');
        }
        return hash(manifest.toString());
    }

    static String hash(String text) {
        try {
            byte[] bytes = text.replace("\r\n", "\n").replace('\r', '\n').getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
