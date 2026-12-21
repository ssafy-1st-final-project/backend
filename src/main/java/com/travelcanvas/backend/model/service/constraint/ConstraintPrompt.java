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
    public static final String FILE = "prompts/interpret-v1.txt";
    public static final int MAX_OUTPUT = 8192;
    final String system;
    final String schema;

    public ConstraintPrompt() throws IOException {
        system = read(FILE).replace("{{TIME_WINDOWS}}", TimeWindows.promptTable());
        schema = read("prompts/interpret-schema.json");
    }

    /** 재시도 안내를 포함해 실제로 사용한 시스템 메시지와 출력 스키마를 식별한다. */
    public String hash(String message) {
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
