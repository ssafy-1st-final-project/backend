package com.travelcanvas.backend.model.service.benchmark.plan;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import com.travelcanvas.backend.model.service.constraint.ConstraintPrompt;
import org.springframework.core.io.ClassPathResource;

/** DEV 교차 검수 전 초안. A1의 해석 부분과 A4·A2의 독립 해석은 같은 조건 형식을 쓴다. */
public record PlanPrompts(Prompt interpret, Prompt oneShot, Prompt plan) {
    private static final String FILE = "prompts/plan-draft-v1.txt";

    public record Prompt(String purpose, String file, String system, String schema) {
        String hash() {
            return digest(system + "\n" + schema);
        }
    }

    static String digest(String text) {
        try {
            var bytes = text.getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    public static PlanPrompts load(ConstraintPrompt prompt) throws IOException {
        String planning = read(FILE);
        String planSchema = read("prompts/plan-draft-schema.json");
        String jointSchema = """
                {
                    "type":"object", "additionalProperties":false, "required":["interpretation","plan"],
                    "properties":{"interpretation":%s, "plan":%s}
                }
                """.formatted(prompt.getSchema(), planSchema);
        // 해석 프롬프트의 단독 실행 지시 두 줄은 공동 작업 지시로 대체한다.
        var rules = prompt.getSystem().split("\n", 3)[2];
        String joint = planning.replace("{{CONDITIONS}}", """
                cards의 nameDesc에서 다음 규칙대로 조건을 뽑아 interpretation에 넣고 그 조건으로 plan을 작성한다.
                """ + rules);
        String separate = planning.replace("{{CONDITIONS}}",
                "conditions로 전달된 조건만 사용한다. 카드 설명을 다시 해석하지 않는다.");
        return new PlanPrompts(
                new Prompt("INTERPRET", ConstraintPrompt.FILE, prompt.getSystem(), prompt.getSchema()),
                new Prompt("PLAN_A1", FILE, joint, jointSchema),
                new Prompt("PLAN_A4", FILE, separate, planSchema));
    }

    private static String read(String path) throws IOException {
        return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
}
