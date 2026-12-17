package com.travelcanvas.backend.exception;

import java.util.List;

import lombok.Builder;

@Builder
public record PlanConflictResponse(String code, String message, List<Long> constraintIds) {
}
