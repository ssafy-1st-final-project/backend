package com.travelcanvas.backend.model.dto.constraint;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ConstraintResponseTest {
    @Test
    void hidesEvidenceInBothBuilderAndResponseStrings() {
        var builder = ConstraintResponse.builder().constraintId(1).type("TIME_WINDOW").sourceSpan("비공개 원문");
        assertThat(builder.toString()).doesNotContain("비공개 원문");
        assertThat(builder.build().toString()).doesNotContain("비공개 원문");
        assertThat(builder.build().sourceSpan()).isEqualTo("비공개 원문");
    }
}
