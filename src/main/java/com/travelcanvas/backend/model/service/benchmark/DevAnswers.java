package com.travelcanvas.backend.model.service.benchmark;

import java.util.Map;

import tools.jackson.databind.JsonNode;

/** 두 사람의 교차 검수 전인 정답 초안이다. 방식 입력과 분리해 채점 시에만 읽는다. */
public record DevAnswers(String status, JsonNode constraints, Map<Long, String> exclusions, Map<Long, Label> labels) {
    public record Label(String region, String theme) {
    }
}
