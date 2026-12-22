package com.travelcanvas.backend.config;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.Locale;

import com.travelcanvas.backend.model.dao.AiCallMapper;
import com.travelcanvas.backend.model.service.ai.AiBudgetLedger;
import com.travelcanvas.backend.model.service.ai.AiCallRunner;
import com.travelcanvas.backend.model.service.ai.AiProvider;
import com.travelcanvas.backend.model.service.arrange.ArrangementModel;
import com.travelcanvas.backend.model.service.arrange.ArrangementPrompt;
import com.travelcanvas.backend.model.service.benchmark.plan.PlanModels;
import com.travelcanvas.backend.model.service.benchmark.plan.PlanPrompts;
import com.travelcanvas.backend.model.service.constraint.ConstraintModel;
import com.travelcanvas.backend.model.service.constraint.ConstraintPrompt;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;

@Configuration(proxyBeanMethods = false)
class AiModelConfig {
    private final Environment env;
    private final AiProvider provider;

    AiModelConfig(Environment env) {
        this.env = env;
        this.provider = selected(env);
    }

    // 설정을 생략한 기존 서버만 OpenAI를 기본으로 쓴다. 잘못된 값은 시작할 때 거절한다.
    private static AiProvider selected(Environment env) {
        return AiProvider.valueOf(env.getProperty("AI_PROVIDER", "OPENAI").strip().toUpperCase(Locale.ROOT));
    }

    @Bean
    AiBudgetLedger aiBudgetLedger(AiCallMapper calls) {
        return new AiBudgetLedger(calls);
    }

    @Bean
    AiCallRunner aiCallRunner(AiBudgetLedger ledger) {
        String budget = switch (provider) {
            case GMS -> env.getProperty("GMS_BUDGET_CREDITS", "25000");
            case OPENAI -> env.getProperty("AI_BUDGET_USD", "15");
        };
        return new AiCallRunner(ledger, provider, new BigDecimal(budget));
    }

    /** 스위치와 키가 모두 준비된 경우에만 서비스와 평가 모델을 등록한다. */
    static final class PaidCallsEnabled implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            var env = context.getEnvironment();
            return !env.matchesProfiles("test-db")
                    && "true".equalsIgnoreCase(env.getProperty("AI_PAID_CALLS_ENABLED"))
                    && !env.getProperty(selected(env).name() + "_API_KEY", "").isBlank();
        }
    }

    @Bean
    @Conditional(PaidCallsEnabled.class)
    ArrangementModel arrangementModel(ArrangementPrompt prompt) {
        return ArrangementModel.openAi(apiKey(), provider.getBaseUrl(), provider.getModel(), prompt);
    }

    @Bean
    @Conditional(PaidCallsEnabled.class)
    ConstraintModel constraintModel(ConstraintPrompt prompt) {
        return ConstraintModel.openAi(apiKey(), provider.getBaseUrl(), provider.getModel(), prompt);
    }

    @Bean
    PlanPrompts planPrompts(ConstraintPrompt prompt) throws IOException {
        return PlanPrompts.load(prompt);
    }

    @Bean
    @Conditional(PaidCallsEnabled.class)
    PlanModels planModels(PlanPrompts prompts) {
        return PlanModels.openAi(apiKey(), provider.getBaseUrl(), provider.getModel(), prompts);
    }

    private String apiKey() {
        return env.getRequiredProperty(provider.name() + "_API_KEY");
    }
}
