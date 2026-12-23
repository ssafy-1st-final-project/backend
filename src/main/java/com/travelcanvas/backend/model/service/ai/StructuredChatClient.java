package com.travelcanvas.backend.model.service.ai;

import java.time.Duration;
import java.util.List;

import com.travelcanvas.backend.model.service.ai.AiModel.Answer;
import lombok.Getter;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatModel.ResponseFormat;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.responses.OpenAiResponsesChatModel;
import org.springframework.ai.openai.responses.OpenAiResponsesChatOptions;

/** 정리와 조건 해석 요청에 같은 저장 금지·재시도 금지 정책을 적용한다. */
public final class StructuredChatClient {
    @Getter private final String model;
    private final ChatClient client;

    public StructuredChatClient(String key, String baseUrl, AiProvider provider, String schema, int maxOutput,
                                Duration timeout) {
        this(key, baseUrl, provider, schema, maxOutput, timeout, provider.getModel());
    }

    public StructuredChatClient(String key, String baseUrl, AiProvider provider, String schema, int maxOutput,
                                Duration timeout, String model) {
        var selected = provider.requireModel(model);
        this.model = selected.name();
        var format = ResponseFormat.builder().type(ResponseFormat.Type.JSON_SCHEMA)
                .jsonSchema(schema).strict(true).build();
        client = switch (selected.api()) {
            case RESPONSES -> {
                // Spring AI의 Responses 요청은 store=false로 고정된다.
                var options = OpenAiResponsesChatOptions.builder().apiKey(key).baseUrl(baseUrl + "/v1")
                        .model(model).maxOutputTokens(maxOutput)
                        .responseFormat(format).timeout(timeout).maxRetries(0).build();
                yield ChatClient.create(OpenAiResponsesChatModel.builder().options(options).build());
            }
            case CHAT -> {
                var options = OpenAiChatOptions.builder().apiKey(key).baseUrl(baseUrl + "/v1")
                        .model(model).store(false).maxCompletionTokens(maxOutput)
                        .responseFormat(format).timeout(timeout).maxRetries(0).build();
                yield ChatClient.create(OpenAiChatModel.builder().options(options).build());
            }
        };
    }

    public Answer call(String system, String input) {
        // 원문에 중괄호가 있어도 템플릿으로 다시 해석하지 않는다.
        var prompt = new Prompt(List.of(new SystemMessage(system), new UserMessage(input)));
        var response = client.prompt(prompt).call().chatResponse();
        var usage = response.getMetadata().getUsage();
        return new Answer(response.getResult().getOutput().getText(),
                usage.getPromptTokens(), usage.getCompletionTokens());
    }
}
