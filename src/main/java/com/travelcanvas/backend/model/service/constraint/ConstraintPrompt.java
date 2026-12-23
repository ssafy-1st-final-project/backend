package com.travelcanvas.backend.model.service.constraint;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import lombok.Getter;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

@Component
@Getter
public final class ConstraintPrompt {
    public static final String FILE = "prompts/interpret-v2.txt";
    public static final int MAX_OUTPUT = 8192;
    final String system;
    final String schema;
    final String legacySchema;

    public ConstraintPrompt() throws IOException {
        system = compile(read(FILE));
        schema = read("prompts/interpret-schema.json");
        legacySchema = read("prompts/interpret-schema-v1.json");
    }

    /** 내장본과 Langfuse 모두 시간대 표 외의 변수나 치환되지 않은 템플릿을 허용하지 않는다. */
    static String compile(String template) {
        String marker = "{{TIME_WINDOWS}}";
        if (!template.contains(marker) || template.replace(marker, "").isBlank()) {
            throw new IllegalArgumentException("시간대 변수와 해석 지시문이 필요합니다.");
        }
        String compiled = template.replace("\r\n", "\n").replace(marker, TimeWindows.promptTable(legacy(template)));
        if (compiled.contains("{{")) {
            throw new IllegalArgumentException("지원하지 않는 프롬프트 변수입니다.");
        }
        return compiled;
    }

    /** 기존 Langfuse 지시문이 식사 슬롯 출력을 명시한 경우에만 당시 응답 형식을 사용한다. */
    static boolean legacy(String system) {
        return system.contains("MEAL_SLOT");
    }

    /** 재시도 안내를 포함해 실제로 사용한 시스템 메시지와 출력 스키마를 식별한다. */
    public String hash(String message) {
        return hash(message, legacy(message) ? legacySchema : schema);
    }

    static String hash(String message, String schema) {
        var bytes = (message + "\n" + schema).getBytes(StandardCharsets.UTF_8);
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private String read(String path) throws IOException {
        return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
}
