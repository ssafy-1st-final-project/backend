package com.travelcanvas.backend.model.service.benchmark;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.TreeMap;

import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

record BenchmarkVersion(String gitCommit, String methodHash, String standardsHash, String settingsHash,
                        String validatorHash, String solverHash, String scorerHash) {
    private static final String SERVICE = "com/travelcanvas/backend/model/service/";

    /** 패키지 실행 시에도 클래스와 기준·프롬프트 리소스의 실제 바이트를 추적한다. */
    static BenchmarkVersion current() throws IOException {
        var commit = System.getenv("GIT_COMMIT");
        if (commit == null || !commit.matches("[a-f0-9]{40}")) {
            commit = git("rev-parse", "HEAD");
            if (!git("status", "--porcelain", "--", "src", "pom.xml", "eval/datasets/dev",
                    "eval/standards").isEmpty()) {
                commit += "-dirty";
            }
        }
        return new BenchmarkVersion(commit, hash(SERVICE + "benchmark/plan/*.class", SERVICE + "benchmark/Dev*.class"),
                hash("eval/standards/itinerary-conditions.json"),
                hash(SERVICE + "ai/*.class", SERVICE + "constraint/ConstraintModel*.class",
                        "prompts/interpret-schema.json"),
                hash(SERVICE + "constraint/*.class", SERVICE + "itinerary/VisitRuleMapper*.class"),
                hash(SERVICE + "planner/**/*.class",
                        "META-INF/maven/ai.timefold.solver/timefold-solver-core/pom.properties"),
                hash(SERVICE + "eval/*.class", SERVICE + "benchmark/plan/PlanAssessment*.class"));
    }

    private static String git(String... args) throws IOException {
        var builder = new ProcessBuilder("git").redirectError(ProcessBuilder.Redirect.DISCARD);
        builder.command().addAll(List.of(args));
        var process = builder.start();
        var output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
        try {
            if (process.waitFor() != 0) {
                throw new IOException("Git 버전 확인 실패");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IOException(ex);
        }
        return output;
    }

    private static String hash(String... paths) throws IOException {
        var resolver = new PathMatchingResourcePatternResolver();
        var entries = new TreeMap<String, byte[]>();
        for (var glob : paths) {
            var resources = resolver.getResources("classpath*:" + glob);
            if (resources.length == 0) {
                throw new IOException("평가 기준을 확인할 수 없습니다.");
            }
            for (var resource : resources) {
                var path = resource.getURL().toString();
                var root = glob.substring(0, glob.indexOf('/') + 1);
                entries.put(path.substring(path.lastIndexOf(root)), resource.getContentAsByteArray());
            }
        }
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            entries.forEach((path, value) -> {
                digest.update(path.getBytes(StandardCharsets.UTF_8));
                digest.update(value);
            });
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
