package com.travelcanvas.backend.config;

import com.travelcanvas.backend.model.service.ai.StructuredChatClient;
import com.travelcanvas.backend.model.service.arrange.ArrangementModel;
import com.travelcanvas.backend.model.service.arrange.ArrangementPrompt;
import com.travelcanvas.backend.model.service.arrange.JejuRules;
import com.travelcanvas.backend.model.service.constraint.ConstraintModel;
import com.travelcanvas.backend.model.service.constraint.ConstraintPrompt;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;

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
            context.registerBean(JsonMapper.class, () -> JsonMapper.builder().build());
            context.register(AiModelConfig.class, JejuRules.class, ArrangementPrompt.class, ConstraintPrompt.class);
            context.refresh();

            String expected = useOpenAi ? StructuredChatClient.MODEL : "stub";
            assertThat(context.getBean(ArrangementModel.class).name()).isEqualTo(expected);
            assertThat(context.getBean(ConstraintModel.class).name()).isEqualTo(expected);
        }
    }
}
