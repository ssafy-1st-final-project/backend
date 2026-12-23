package com.travelcanvas.backend.model.service.ai;

import java.math.BigDecimal;
import java.util.List;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 제공자마다 운영 모델을 첫 번째에 두고 전송 경로와 100만 토큰당 단가를 함께 고정한다. */
@RequiredArgsConstructor
public enum AiProvider {
    OPENAI("https://api.openai.com", List.of(
            new Model("gpt-6.2-sol", Api.CHAT, 2, 10))),
    GMS("https://gms.ssafy.io/gmsapi/api.openai.com", List.of(
            new Model("gpt-6-luna", Api.RESPONSES, 1_000, 5_000),
            new Model("gpt-6.1-sol", Api.RESPONSES, 20_000, 100_000)));

    @Getter private final String baseUrl;
    private final List<Model> supported;

    enum Api { CHAT, RESPONSES }

    record Model(String name, Api api, long inputRate, long outputRate) {
        BigDecimal cost(int input, int output) {
            return BigDecimal.valueOf(inputRate * input + outputRate * output, 6);
        }
    }

    public String getModel() {
        return supported.getFirst().name();
    }

    public List<String> models() {
        return supported.stream().map(Model::name).toList();
    }

    Model requireModel(String name) {
        return supported.stream().filter(model -> model.name().equals(name)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("현재 제공자에서 지원하지 않는 모델입니다."));
    }

    /** 단일 요금제는 제공자 기준을 유지하고 여러 모델을 지원할 때는 호출할 모델의 단가를 확정한다. */
    Model billingModel(String name) {
        return supported.size() == 1 ? supported.getFirst() : requireModel(name);
    }

    public BigDecimal cost(int input, int output) {
        return supported.getFirst().cost(input, output);
    }

    public BigDecimal cost(String model, int input, int output) {
        return requireModel(model).cost(input, output);
    }
}
