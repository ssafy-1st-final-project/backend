package com.travelcanvas.backend.model.service.constraint;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.travelcanvas.backend.model.service.ai.AiCallRunner;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 평가 조회와 운영 캐시를 분리해 후보 버전이나 내장본이 다른 경로의 정상 조회로 기록되지 않게 한다. */
public final class ConstraintPrompts implements AutoCloseable {
    public static final String DEFAULT_NAME = "itinerary-conditions";
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
                    DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final Snapshot builtin;
    private final String legacySchema;
    private final long ttlNanos;
    private final Duration timeout;
    private final String endpoint;
    private final String listEndpoint;
    private final String authorization;
    private final HttpClient client;
    private Snapshot cached;
    private long refreshAt;

    public ConstraintPrompts(ConstraintPrompt prompt) {
        this(prompt, DEFAULT_NAME, Duration.ZERO, Duration.ofSeconds(2), "", "", "");
    }

    public ConstraintPrompts(ConstraintPrompt prompt, String name, Duration ttl, Duration timeout,
                             String base, String publicKey, String secretKey) {
        if (name.isBlank() || name.length() > 255 || ttl.isNegative() || !timeout.isPositive()) {
            throw new IllegalArgumentException("조건 해석 프롬프트 이름과 갱신·대기 시간을 확인하세요.");
        }
        builtin = new Snapshot(name, null, "BUILTIN", prompt.hash(prompt.system), prompt.system, prompt.schema);
        legacySchema = prompt.legacySchema;
        this.ttlNanos = ttl.toNanos();
        this.timeout = timeout;
        var path = base + "/api/public/v2/prompts";
        var encodedName = URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20");
        this.endpoint = path + "/" + encodedName;
        this.listEndpoint = path + "?name=" + encodedName;
        boolean enabled = !publicKey.isBlank() && !secretKey.isBlank();
        this.authorization = enabled ? "Basic " + Base64.getEncoder().encodeToString(
                (publicKey + ":" + secretKey).getBytes(StandardCharsets.UTF_8)) : null;
        this.client = enabled ? HttpClient.newBuilder().connectTimeout(timeout).build() : null;
    }

    /** 한 분석 또는 평가가 끝날 때까지 전달하는 불변 값이다. 재시도 안내까지 실제 메시지로 해시한다. */
    public record Snapshot(String name, Integer version, String source, String hash, String system, String schema) {
        Snapshot append(String notice) {
            String changed = system + notice;
            return new Snapshot(name, version, source, ConstraintPrompt.hash(changed, schema), changed, schema);
        }

        public AiCallRunner.Request request(long boardId, ConstraintModel model, String payload) {
            String file = version == null ? ConstraintPrompt.FILE : "langfuse";
            return new AiCallRunner.Request(boardId, "INTERPRET", model, file, hash, system, schema,
                    ConstraintPrompt.MAX_OUTPUT, payload, name, version, source);
        }

        @Override
        public String toString() {
            return "Snapshot[name=" + name + ", version=" + version + ", source=" + source + "]";
        }
    }

    public Snapshot builtin() {
        return builtin;
    }

    /** 만료 후 첫 분석만 갱신한다. 장애 때에도 매 요청마다 타임아웃을 기다리지 않는다. */
    public synchronized Snapshot production() {
        if (client == null) {
            return builtin;
        }
        if (cached == null || System.nanoTime() - refreshAt >= 0) {
            try {
                cached = label("production");
            } catch (IllegalArgumentException unavailable) {
                cached = cached == null || cached.version() == null ? builtin
                        : new Snapshot(cached.name(), cached.version(), "LAST_GOOD", cached.hash(),
                                cached.system(), cached.schema());
            }
            refreshAt = System.nanoTime() + ttlNanos;
        }
        return cached;
    }

    /** 화면의 번호 조회는 운영 캐시를 바꾸지 않는다. */
    public Snapshot label(String label) {
        if (!allowed(label)) {
            throw new IllegalArgumentException("지원하지 않는 라벨입니다.");
        }
        return fetch(label, null);
    }

    private boolean allowed(String label) {
        return "production".equals(label) || "candidate".equals(label);
    }

    /** 과금 전 선택한 버전을 원격에서 직접 확인한다. 실패하면 대체본을 반환하지 않는다. */
    public Snapshot evaluation(int version) {
        if (version < 1) {
            throw new IllegalArgumentException("평가 버전을 확인하세요.");
        }
        return fetch(null, version);
    }

    /** 카탈로그에는 같은 이름으로 등록된 번호만 보낸다. 본문 검증은 실행 직전에 다시 한다. */
    public List<Integer> versions() {
        var data = get(listEndpoint).path("data");
        if (!data.isArray()) {
            throw new IllegalArgumentException("Langfuse 버전 목록을 확인할 수 없습니다.");
        }
        var versions = new ArrayList<Integer>();
        for (var entry : data) {
            if (!builtin.name().equals(entry.path("name").asString("")) || !entry.path("versions").isArray()) {
                continue;
            }
            for (var number : entry.path("versions")) {
                if (number.isIntegralNumber() && number.canConvertToInt() && number.asInt() > 0) {
                    versions.add(number.asInt());
                }
            }
        }
        return List.copyOf(versions);
    }

    private Snapshot fetch(String label, Integer version) {
        String query = label == null ? "?version=" + version : "?label=" + label;
        return validate(get(endpoint + query), label, version);
    }

    private JsonNode get(String url) {
        if (client == null) {
            throw new IllegalArgumentException("Langfuse 연결이 비활성화되었습니다.");
        }
        var request = HttpRequest.newBuilder(URI.create(url))
                .header("Authorization", authorization).timeout(timeout).GET().build();
        var pending = client.sendAsync(request, BodyHandlers.ofByteArray());
        try {
            // 본문을 전송하다 멈추는 경우까지 포함해 전체 대기 시간을 제한한다.
            var response = pending.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (response.statusCode() != 200) {
                throw new IllegalArgumentException("Langfuse 프롬프트 조회 실패 (" + response.statusCode() + ")");
            }
            return JSON.readTree(response.body());
        } catch (InterruptedException interrupted) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw new IllegalArgumentException("Langfuse 프롬프트 조회가 중단되었습니다.");
        } catch (ExecutionException | TimeoutException | JacksonException failed) {
            pending.cancel(true);
            throw new IllegalArgumentException("Langfuse 프롬프트를 확인할 수 없습니다.");
        }
    }

    private Snapshot validate(JsonNode result, String label, Integer version) {
        var number = result.path("version");
        var labels = result.path("labels");
        var text = result.path("prompt");
        // 라벨 조회만 라벨 일치를 요구한다. 평가에서는 라벨이 이동해도 선택한 정확한 번호를 쓴다.
        boolean selected = label == null || labels.isArray() && labels.valueStream().filter(JsonNode::isString)
                .map(JsonNode::asString).anyMatch(label::equals);
        if (!selected || !result.path("name").isString() || !builtin.name().equals(result.path("name").asString())
                || !text.isString()
                || !"text".equals(result.path("type").asString(""))
                || !number.isIntegralNumber() || !number.canConvertToInt() || number.asInt() < 1
                || (version != null && number.asInt() != version)) {
            throw new IllegalArgumentException("조건 해석 프롬프트의 이름·유형·버전이 일치하지 않습니다.");
        }
        String system = ConstraintPrompt.compile(text.asString());
        String schema = ConstraintPrompt.legacy(system) ? legacySchema : builtin.schema();
        String hash = ConstraintPrompt.hash(system, schema);
        return new Snapshot(builtin.name(), number.asInt(), "LANGFUSE", hash, system, schema);
    }

    @Override
    public void close() {
        if (client != null) {
            client.close();
        }
    }
}
