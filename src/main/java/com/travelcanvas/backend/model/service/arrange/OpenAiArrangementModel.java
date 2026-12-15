package com.travelcanvas.backend.model.service.arrange;

import java.time.Duration;
import java.util.List;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatModel.ResponseFormat;
import org.springframework.ai.openai.OpenAiChatOptions;

final class OpenAiArrangementModel implements ArrangementModel {
    static final int MAX_OUTPUT = 4096;
    private static final String MODEL = "gpt-6.2-sol";
    private final ChatClient client;

    OpenAiArrangementModel(String key, String baseUrl, String schema) {
        var format = ResponseFormat.builder().type(ResponseFormat.Type.JSON_SCHEMA)
                .jsonSchema(schema).strict(true).build();
        var options = OpenAiChatOptions.builder().apiKey(key).baseUrl(baseUrl + "/v1")
                .model(MODEL).store(false).maxCompletionTokens(MAX_OUTPUT)
                .responseFormat(format).timeout(Duration.ofSeconds(8)).maxRetries(0).build();
        client = ChatClient.create(OpenAiChatModel.builder().options(options).build());
    }

    @Override
    public String name() {
        return MODEL;
    }

    @Override
    public Answer call(String system, String input) {
        // 원문에 중괄호가 있어도 템플릿으로 다시 해석하지 않는다.
        var prompt = new Prompt(List.of(new SystemMessage(system), new UserMessage(input)));
        var response = client.prompt(prompt).call().chatResponse();
        var usage = response.getMetadata().getUsage();
        return new Answer(response.getResult().getOutput().getText(),
                usage.getPromptTokens(), usage.getCompletionTokens());
    }
}
