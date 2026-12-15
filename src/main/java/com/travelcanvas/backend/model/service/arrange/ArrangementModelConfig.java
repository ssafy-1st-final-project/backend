package com.travelcanvas.backend.model.service.arrange;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
class ArrangementModelConfig {

    @Bean
    ArrangementModel arrangementModel(@Value("${AI_PAID_CALLS_ENABLED:false}") String enabled,
                                      @Value("${OPENAI_API_KEY:}") String key,
                                      JejuRules rules, JsonMapper json, ArrangementPrompt prompt) {
        if (!"true".equalsIgnoreCase(enabled) || key.isBlank()) {
            return new StubArrangementModel(rules, json);
        }
        return new OpenAiArrangementModel(key, "https://api.openai.com", prompt.schema);
    }
}
