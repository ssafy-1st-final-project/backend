package com.travelcanvas.backend.model.service.arrange;

import java.time.Duration;

import com.travelcanvas.backend.model.service.ai.AiProvider;
import com.travelcanvas.backend.model.service.ai.StructuredChatClient;

final class OpenAiArrangementModel implements ArrangementModel {
    static final int MAX_OUTPUT = 4096;
    private final StructuredChatClient client;

    OpenAiArrangementModel(String key, String baseUrl, AiProvider provider, String schema) {
        client = new StructuredChatClient(key, baseUrl, provider, schema, MAX_OUTPUT, Duration.ofSeconds(10));
    }

    @Override
    public String name() {
        return client.getModel();
    }

    @Override
    public Answer call(String system, String input) {
        return client.call(system, input);
    }
}
