package com.travelcanvas.backend.model.service.ai;

import java.util.List;
import java.util.Map;

/** 로컬 모의 서버에서 모델별 메시지와 토큰 사용량을 함께 반환한다. */
public final class GmsResponses {
    private GmsResponses() {
    }

    public static Map<String, Object> chatCompletion(String text, int input, int output) {
        var message = Map.of("role", "assistant", "content", text);
        var choice = Map.of("index", 0, "finish_reason", "stop", "message", message);
        var usage = Map.of("prompt_tokens", input, "completion_tokens", output, "total_tokens", input + output);
        return Map.of("id", "chatcmpl_test", "object", "chat.completion", "created", 1, "model", "gpt-4o-mini",
                "choices", List.of(choice), "usage", usage);
    }

    public static Map<String, Object> completed(String text, int input, int output) {
        var content = Map.of("type", "output_text", "text", text, "annotations", List.of());
        var message = Map.of("id", "msg_test", "type", "message", "status", "completed",
                "role", "assistant", "content", List.of(content));
        var usage = Map.of("input_tokens", input, "output_tokens", output, "total_tokens", input + output);
        return Map.of("id", "resp_test", "object", "response", "created_at", 1, "model", "gpt-6-luna",
                "status", "completed", "output", List.of(message), "usage", usage);
    }
}
