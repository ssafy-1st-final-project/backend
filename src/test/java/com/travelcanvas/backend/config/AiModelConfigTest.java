package com.travelcanvas.backend.config;

import java.util.ArrayList;
import java.util.List;

import com.travelcanvas.backend.model.dao.AiCallMapper;
import com.travelcanvas.backend.model.service.ai.AiProvider;
import com.travelcanvas.backend.model.service.ai.StructuredChatClient;
import com.travelcanvas.backend.model.service.arrange.ArrangementModel;
import com.travelcanvas.backend.model.service.arrange.ArrangementPrompt;
import com.travelcanvas.backend.model.service.constraint.ConstraintModel;
import com.travelcanvas.backend.model.service.constraint.ConstraintPrompt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;

class AiModelConfigTest {
    @ParameterizedTest
    @CsvSource({
            "GMS,    gms-only,    https://gms.ssafy.io/gmsapi/api.openai.com, gpt-6-luna",
            "OPENAI, direct-only, https://api.openai.com,                     gpt-6.2-sol"
    })
    void routesAllClientsToTheMatchingHostWithOnlyItsKey(String provider, String key, String host, String model) {
        var env = new MockEnvironment().withProperty("AI_PROVIDER", provider)
                .withProperty("AI_PAID_CALLS_ENABLED", "true")
                .withProperty("GMS_API_KEY", "gms-only").withProperty("OPENAI_API_KEY", "direct-only");
        var routes = new ArrayList<List<?>>();
        var schemas = new ArrayList<String>();
        try (var clients = mockConstruction(StructuredChatClient.class, (client, args) -> {
                 routes.add(args.arguments().subList(0, 3));
                 schemas.add((String) args.arguments().get(3));
             });
             var context = context(env)) {
            // 정리에는 운영 모델 하나를, 조건 해석에는 제공자가 지원하는 모델별로 두 세대의 스키마를 쓴다.
            var prompts = context.getBean(ConstraintPrompt.class);
            int modelCount = AiProvider.valueOf(provider).models().size();
            assertThat(clients.constructed()).hasSize(1 + 2 * modelCount);
            assertThat(schemas).filteredOn(prompts.getSchema()::equals).hasSize(modelCount);
            assertThat(schemas).filteredOn(prompts.getLegacySchema()::equals).hasSize(modelCount);
            assertThat(routes).containsOnly(List.of(key, host, AiProvider.valueOf(provider)));
            assertThat(AiProvider.valueOf(provider).getModel()).isEqualTo(model);
        }
    }

    @Test
    void rejectsUnknownProviderInsteadOfDefaultingToDirectCalls() {
        var env = new MockEnvironment().withProperty("AI_PROVIDER", "GMSS");
        assertThatIllegalArgumentException().isThrownBy(() -> new AiModelConfig(env));
    }

    @ParameterizedTest
    @CsvSource({
            ",     OPENAI, mock, mock, local,   ",
            "false,GMS,    mock, mock, local,   ",
            "yes,  GMS,    mock, mock, local,   ",
            "true, OPENAI,     , mock, local,   ",
            "true, GMS,    mock,     , local,   ",
            "true, GMS,    mock, ' ',  local,   ",
            "true, GMS,    mock, mock, test-db, ",
            "true, OPENAI, mock, mock, test-db, ",
            "true,       , mock,     , local,   gpt-6.2-sol",
            "true, OPENAI, mock, mock, local,   gpt-6.2-sol",
            "true, GMS,        , mock, local,   gpt-6-luna",
            "true, GMS,    mock, mock, local,   gpt-6-luna"
    })
    void bothModelsRequireTheSelectedKeyAndExplicitSwitch(String enabled, String provider, String openAiKey,
                                                         String gmsKey, String profile, String expectedModel) {
        var env = new MockEnvironment();
        env.setActiveProfiles(profile);
        if (enabled != null) {
            env.setProperty("AI_PAID_CALLS_ENABLED", enabled);
        }
        if (provider != null) {
            env.setProperty("AI_PROVIDER", provider);
        }
        if (openAiKey != null) {
            env.setProperty("OPENAI_API_KEY", openAiKey);
        }
        if (gmsKey != null) {
            env.setProperty("GMS_API_KEY", gmsKey);
        }
        try (var context = context(env)) {
            if (expectedModel != null) {
                assertThat(context.getBean(ArrangementModel.class).name()).isEqualTo(expectedModel);
                assertThat(context.getBean(ConstraintModel.class).name()).isEqualTo(expectedModel);
            } else {
                assertThat(context.getBeansOfType(ArrangementModel.class)).isEmpty();
                assertThat(context.getBeansOfType(ConstraintModel.class)).isEmpty();
            }
        }
    }

    private AnnotationConfigApplicationContext context(MockEnvironment env) {
        var context = new AnnotationConfigApplicationContext();
        context.setEnvironment(env);
        context.registerBean(AiCallMapper.class, () -> mock(AiCallMapper.class));
        context.register(AiModelConfig.class, ArrangementPrompt.class, ConstraintPrompt.class);
        context.refresh();
        return context;
    }
}
