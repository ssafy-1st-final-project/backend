package com.travelcanvas.backend.config;

import com.travelcanvas.backend.model.service.arrange.ArrangementModel;
import com.travelcanvas.backend.model.service.arrange.ArrangementPrompt;
import com.travelcanvas.backend.model.service.constraint.ConstraintModel;
import com.travelcanvas.backend.model.service.constraint.ConstraintPrompt;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.type.AnnotatedTypeMetadata;

@Configuration(proxyBeanMethods = false)
@Conditional(AiModelConfig.PaidCallsEnabled.class)
class AiModelConfig {
    private static final String OPENAI_BASE_URL = "https://api.openai.com";
    private final String apiKey;

    AiModelConfig(@Value("${OPENAI_API_KEY}") String apiKey) {
        this.apiKey = apiKey;
    }

    /** 스위치와 키가 모두 준비된 경우에만 두 모델을 등록한다. */
    static final class PaidCallsEnabled implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            var env = context.getEnvironment();
            return "true".equalsIgnoreCase(env.getProperty("AI_PAID_CALLS_ENABLED"))
                    && !env.getProperty("OPENAI_API_KEY", "").isBlank();
        }
    }

    @Bean
    ArrangementModel arrangementModel(ArrangementPrompt prompt) {
        return ArrangementModel.openAi(apiKey, OPENAI_BASE_URL, prompt);
    }

    @Bean
    ConstraintModel constraintModel(ConstraintPrompt prompt) {
        return ConstraintModel.openAi(apiKey, OPENAI_BASE_URL, prompt);
    }
}
