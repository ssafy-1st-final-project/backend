package com.travelcanvas.backend.model.service.benchmark;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;

import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

@Component
@RequiredArgsConstructor
public class DevDataset {
    private static final String DIRECTORY = "eval/datasets/dev/";
    private static final List<String> IDS = IntStream.rangeClosed(1, 20)
            .mapToObj(i -> String.format(Locale.ROOT, "dev%02d", i)).toList();

    private final JsonMapper json;
    // DEV 입력·정답 최대 40개를 처음 읽은 내용으로 고정해 해시와 각 반복의 원문을 일치시킨다.
    private final ConcurrentHashMap<String, String> documents = new ConcurrentHashMap<>();

    /** 사용자 경로나 디렉터리 탐색 없이 명시한 DEV 자료만 연다. */
    public List<DevScenario> scenarios() {
        return IDS.stream().map(this::scenario).toList();
    }

    public DevScenario scenario(String id) {
        return parseScenario(id, read(id, ""));
    }

    /** 자료 출처나 예시 ID가 중복된 문서를 먼저 거부해 다른 출처가 합성 예시로 덮이지 않게 한다. */
    DevScenario parseScenario(String id, String content) {
        var tree = json.reader(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
                DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(content);
        var input = json.treeToValue(tree, DevScenario.Input.class);
        if (!id.equals(input.id())) {
            throw new IllegalStateException("시나리오 ID가 파일명과 다릅니다.");
        }
        return input.scenario();
    }

    public DevAnswers answers(String id) {
        return json.readValue(read(id, "answers/"), DevAnswers.class);
    }

    public String inputHash(String id) {
        return digest(read(id, ""));
    }

    public String answerHash(String id) {
        return digest(read(id, "answers/"));
    }

    /** 채점 결과의 재현용 해시에는 그때 사용한 정답도 포함한다. */
    public String hash(String id) {
        return digest(read(id, "") + read(id, "answers/"));
    }

    private String read(String id, String folder) {
        if (id == null || !IDS.contains(id)) {
            throw new IllegalArgumentException("선택할 수 없는 DEV 시나리오입니다.");
        }
        return documents.computeIfAbsent(DIRECTORY + folder + id + ".json", DevDataset::load);
    }

    private static String load(String path) {
        try {
            return new ClassPathResource(path)
                    .getContentAsString(StandardCharsets.UTF_8).replace("\r\n", "\n");
        } catch (IOException ex) {
            throw new IllegalStateException("DEV 시나리오 파일을 읽지 못했습니다.", ex);
        }
    }

    public static String digest(String data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(data.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
