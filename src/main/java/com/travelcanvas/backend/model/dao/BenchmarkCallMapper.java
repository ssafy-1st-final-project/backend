package com.travelcanvas.backend.model.dao;

import java.math.BigDecimal;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface BenchmarkCallMapper {
    int countByRun(@Param("runId") String runId);

    List<Usage> forTrace(@Param("traceId") String traceId);

    record Usage(String purpose, String model, String promptHash, int inputTokens, int outputTokens,
                 BigDecimal cost, long latencyMs, String status) {
    }
}
