package com.travelcanvas.backend.config;

import com.travelcanvas.backend.model.service.ai.StructuredChatClient;
import com.travelcanvas.backend.model.service.arrange.ArrangementModel;
import com.travelcanvas.backend.model.service.arrange.ArrangementPrompt;
import com.travelcanvas.backend.model.service.constraint.ConstraintModel;
import com.travelcanvas.backend.model.service.constraint.ConstraintPrompt;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;

class AiModelConfigTest {
    @ParameterizedTest
    @CsvSource({
            ", mock, false",
            "false, mock, false",
            "yes, mock, false",
            "true, , false",
            "true, ' ', false",
            "true, mock, true"
    })
    void bothModelsRequireAnExplicitSwitchAndNonBlankKey(String enabled, String key, boolean useOpenAi) {
        var env = new MockEnvironment();
        if (enabled != null) {
            env.setProperty("AI_PAID_CALLS_ENABLED", enabled);
        }
        if (key != null) {
            env.setProperty("OPENAI_API_KEY", key);
        }
        try (var context = new AnnotationConfigApplicationContext()) {
            context.setEnvironment(env);
            context.register(AiModelConfig.class, ArrangementPrompt.class, ConstraintPrompt.class);
            context.refresh();

            if (useOpenAi) {
                assertThat(context.getBean(ArrangementModel.class).name()).isEqualTo(StructuredChatClient.MODEL);
                assertThat(context.getBean(ConstraintModel.class).name()).isEqualTo(StructuredChatClient.MODEL);
            } else {
                assertThat(context.getBeansOfType(ArrangementModel.class)).isEmpty();
                assertThat(context.getBeansOfType(ConstraintModel.class)).isEmpty();
            }
        }
    }
}
