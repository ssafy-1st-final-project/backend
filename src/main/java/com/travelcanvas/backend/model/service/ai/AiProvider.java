package com.travelcanvas.backend.model.service.ai;

import java.math.BigDecimal;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 선택한 모델의 토큰 단가와 전송 대상을 함께 고정한다. 단가는 100만 토큰당 달러 또는 크레딧이다. */
@RequiredArgsConstructor
public enum AiProvider {
    OPENAI("https://api.openai.com", "gpt-6.2-sol", 2, 10),
    GMS("https://gms.ssafy.io/gmsapi/api.openai.com", "gpt-4o-mini", 1_500, 6_000);

    @Getter private final String baseUrl;
    @Getter private final String model;
    private final long inputRate;
    private final long outputRate;

    public BigDecimal cost(int input, int output) {
        return BigDecimal.valueOf(inputRate * input + outputRate * output, 6);
    }
}
