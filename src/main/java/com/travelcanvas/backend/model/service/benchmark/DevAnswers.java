package com.travelcanvas.backend.model.service.benchmark;

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import tools.jackson.databind.JsonNode;

/** 팀의 정답 초안은 모델 입력과 분리해 채점 시에만 읽는다. */
@JsonIgnoreProperties("labels")
public record DevAnswers(String status, JsonNode constraints, Map<Long, String> exclusions) {
}
