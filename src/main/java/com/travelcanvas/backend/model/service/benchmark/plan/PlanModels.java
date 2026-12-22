package com.travelcanvas.backend.model.service.benchmark.plan;

import java.time.Duration;

import com.travelcanvas.backend.model.service.ai.AiModel;
import com.travelcanvas.backend.model.service.ai.StructuredChatClient;
import com.travelcanvas.backend.model.service.constraint.ConstraintPrompt;

public record PlanModels(AiModel oneShot, AiModel plan) {
    /** 한 번에 계획할 때와 해석 후 계획할 때 모델·출력 한도·시간 제한은 동일하다. */
    public static PlanModels openAi(String key, String baseUrl, String model, PlanPrompts prompts) {
        return new PlanModels(client(key, baseUrl, model, prompts.oneShot().schema()),
                client(key, baseUrl, model, prompts.plan().schema()));
    }

    private static AiModel client(String key, String baseUrl, String model, String schema) {
        var client = new StructuredChatClient(key, baseUrl, model, schema, ConstraintPrompt.MAX_OUTPUT,
                Duration.ofSeconds(60));
        return new AiModel() {
            @Override
            public String name() {
                return model;
            }

            @Override
            public Answer call(String system, String input) {
                return client.call(system, input);
            }
        };
    }
}
