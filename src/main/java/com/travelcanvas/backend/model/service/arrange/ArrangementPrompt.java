package com.travelcanvas.backend.model.service.arrange;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

@Component
public final class ArrangementPrompt {
    static final String FILE = "prompts/arrange-v1.txt";
    final String system;
    final String schema;
    final String hash;

    ArrangementPrompt() throws IOException, NoSuchAlgorithmException {
        system = read(FILE) + "\n" + read("eval/standards/jeju-arrangement.json");
        schema = read("prompts/arrange-schema.json");
        byte[] bytes = (system + "\n" + schema).getBytes(StandardCharsets.UTF_8);
        hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private String read(String path) throws IOException {
        return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
}
