package com.travelcanvas.backend.controller;

import java.io.IOException;
import java.util.NoSuchElementException;
import java.util.UUID;

import com.travelcanvas.backend.exception.ApiError;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Catalog;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.History;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Request;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Run;
import com.travelcanvas.backend.model.service.benchmark.BenchmarkService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestController
@RequestMapping(path = "/api/v1/benchmarks", produces = MediaType.APPLICATION_JSON_VALUE)
@RequiredArgsConstructor
@Tag(name = "개발자 DEV 평가")
@ApiResponse(responseCode = "401", description = "로그인 필요",
        content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
@ApiResponse(responseCode = "403", description = "개발자 권한 또는 유효한 CSRF 토큰 필요",
        content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
public class BenchmarkController {
    private final BenchmarkService service;

    @GetMapping("/catalog")
    @Operation(summary = "DEV 시나리오·전체 프롬프트 버전·운영 및 후보 표시·제공자·예상 단가 조회")
    @ApiResponse(responseCode = "200", description = "선택 가능한 DEV 시나리오, 모델별 1회 예상 비용과 비용 단위")
    Catalog catalog() {
        return service.catalog();
    }

    @PostMapping("/runs")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @SecurityRequirement(name = "csrfToken")
    @Operation(summary = "선택한 평가 접수", description = "LIVE는 catalog의 models 중 하나를 선택할 수 있습니다. "
            + "GMS LIVE는 Luna와 Sol을 한 건씩 동시에 실행할 수 있습니다. "
            + "실행마다 새 requestId를 부여합니다. 접수 응답이 끊기면 기존 ID로 조회합니다.")
    @ApiResponse(responseCode = "202", description = "접수 상태 또는 같은 ID의 기존 실행")
    @ApiResponse(responseCode = "400", description = "선택·요청 ID 또는 예상 비용 오류",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "같은 모델이 실행 중이거나 단독 실행 또는 기존 실행 ID와 충돌",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    Run start(@RequestBody Request request) throws IOException {
        return service.start(request, null, true);
    }

    @GetMapping("/runs")
    @Operation(summary = "과거 평가와 진행 상황 조회")
    @ApiResponse(responseCode = "200", description = "최근 실행부터 정렬한 목록")
    History history() throws IOException {
        return History.builder().items(service.history()).build();
    }

    @GetMapping("/runs/{id}")
    @Operation(summary = "실행별 상태·비용·평가 지표 조회")
    @ApiResponse(responseCode = "200", description = "실행 상태와 현재까지 저장한 결과")
    @ApiResponse(responseCode = "400", description = "실행 ID 형식 오류",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "실행 없음",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    Run get(@PathVariable UUID id) throws IOException {
        return service.get(id);
    }

    @GetMapping(path = "/runs/{id}/csv", produces = "text/csv;charset=UTF-8")
    @Operation(summary = "저장된 평가 결과 다운로드")
    @ApiResponse(responseCode = "200", description = "시나리오·버전·반복별 CSV",
            content = @Content(mediaType = "text/csv", schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "400", description = "실행 ID 형식 오류",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "실행 없음",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    ResponseEntity<String> csv(@PathVariable UUID id) throws IOException {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=" + id + ".csv")
                .body(service.csv(id));
    }

    @ExceptionHandler({IllegalArgumentException.class, MethodArgumentTypeMismatchException.class,
            HttpMessageNotReadableException.class})
    ResponseEntity<ApiError> invalid() {
        var error = ApiError.builder().code("ERR_INVALID_BENCHMARK")
                .message("실행 ID와 선택 항목, 예상 비용을 확인하세요.").build();
        return ResponseEntity.badRequest().contentType(MediaType.APPLICATION_JSON).body(error);
    }

    @ExceptionHandler(IllegalStateException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    ApiError busy() {
        return ApiError.builder().code("ERR_BENCHMARK_BUSY")
                .message("다른 평가와 충돌했습니다. 실행 기록을 새로고침하고 모델을 확인하세요.").build();
    }

    @ExceptionHandler(NoSuchElementException.class)
    ResponseEntity<ApiError> missing() {
        var error = ApiError.builder().code("ERR_NOT_FOUND").message("저장된 실행이 없습니다.").build();
        return ResponseEntity.status(HttpStatus.NOT_FOUND).contentType(MediaType.APPLICATION_JSON).body(error);
    }
}
