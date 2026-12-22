package com.travelcanvas.backend.model.dao;

import java.math.BigDecimal;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface AiCallMapper {
    int lockProvider(@Param("provider") String provider);

    BigDecimal totalCost(@Param("provider") String provider);

    BigDecimal openAiEvaluationCost();

    void reserve(Call call);

    void complete(@Param("id") long id, @Param("input") int input, @Param("output") int output,
                  @Param("cost") BigDecimal cost, @Param("latency") long latency, @Param("status") String status);

    @Getter
    @RequiredArgsConstructor
    class Call {
        @Setter private Long id;
        @Setter private String runId;
        @Setter private String promptName;
        @Setter private Integer promptVersion;
        @Setter private String promptSource;
        private final long boardId;
        private final String purpose;
        private final String provider;
        private final String model;
        private final String promptFile;
        private final String promptHash;
        private final BigDecimal cost;
        private final String traceId;
    }
}
