package com.travelcanvas.backend.model.service.constraint;

import com.travelcanvas.backend.model.service.ai.StructuredChatClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
class ConstraintModelConfig {

    @Bean
    ConstraintModel constraintModel(@Value("${AI_PAID_CALLS_ENABLED:false}") String enabled,
                                    @Value("${OPENAI_API_KEY:}") String key,
                                    JsonMapper json, ConstraintPrompt prompt) {
        if (!"true".equalsIgnoreCase(enabled) || key.isBlank()) {
            return new StubConstraintModel(json);
        }
        var client = new StructuredChatClient(key, "https://api.openai.com", prompt.schema,
                ConstraintPrompt.MAX_OUTPUT);
        return new ConstraintModel() {
            @Override
            public String name() {
                return StructuredChatClient.MODEL;
            }

            @Override
            public Answer call(String system, String input) {
                return client.call(system, input);
            }
        };
    }
}
