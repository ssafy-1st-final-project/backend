package com.travelcanvas.backend.model.service.arrange;

import com.travelcanvas.backend.model.service.ai.StructuredChatClient;

final class OpenAiArrangementModel implements ArrangementModel {
    static final int MAX_OUTPUT = 4096;
    private final StructuredChatClient client;

    OpenAiArrangementModel(String key, String baseUrl, String schema) {
        client = new StructuredChatClient(key, baseUrl, schema, MAX_OUTPUT);
    }

    @Override
    public String name() {
        return StructuredChatClient.MODEL;
    }

    @Override
    public Answer call(String system, String input) {
        return client.call(system, input);
    }
}
