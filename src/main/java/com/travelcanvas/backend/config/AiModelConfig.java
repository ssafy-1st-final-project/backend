package com.travelcanvas.backend.config;

import com.travelcanvas.backend.model.service.arrange.ArrangementModel;
import com.travelcanvas.backend.model.service.arrange.ArrangementPrompt;
import com.travelcanvas.backend.model.service.arrange.JejuRules;
import com.travelcanvas.backend.model.service.constraint.ConstraintModel;
import com.travelcanvas.backend.model.service.constraint.ConstraintPrompt;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
class AiModelConfig {
    private static final String OPENAI_BASE_URL = "https://api.openai.com";
    private final String apiKey;

    /** 정리와 조건 해석 모두 유료 호출을 명시적으로 켠 경우에만 키를 사용한다. */
    AiModelConfig(@Value("${AI_PAID_CALLS_ENABLED:false}") String enabled,
                  @Value("${OPENAI_API_KEY:}") String key) {
        apiKey = "true".equalsIgnoreCase(enabled) ? key : "";
    }

    @Bean
    ArrangementModel arrangementModel(JejuRules rules, JsonMapper json, ArrangementPrompt prompt) {
        return apiKey.isBlank() ? ArrangementModel.stub(rules, json)
                : ArrangementModel.openAi(apiKey, OPENAI_BASE_URL, prompt);
    }

    @Bean
    ConstraintModel constraintModel(JsonMapper json, ConstraintPrompt prompt) {
        return apiKey.isBlank() ? ConstraintModel.stub(json)
                : ConstraintModel.openAi(apiKey, OPENAI_BASE_URL, prompt);
    }
}
