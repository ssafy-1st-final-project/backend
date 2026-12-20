package com.travelcanvas.backend.controller;

import com.travelcanvas.backend.config.AccountPrincipal;
import com.travelcanvas.backend.exception.ApiError;
import com.travelcanvas.backend.exception.PlanConflictResponse;
import com.travelcanvas.backend.model.dto.itinerary.ItineraryResponse;
import com.travelcanvas.backend.model.service.itinerary.ItineraryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@Tag(name = "여행 일정")
@SecurityRequirement(name = "csrfToken")
public class ItineraryController {
    private final ItineraryService service;

    @PostMapping(path = "/api/v1/candidate-sets/{candidateSetId}/itineraries",
            produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "현재 조건으로 새 일정 초안 계산", description = "방문과 제외를 모두 저장합니다. "
            + "시작 시각은 분 단위로 올리고 종료 시각은 내립니다. 1분도 남지 않으면 방문이 없습니다. "
            + "직선거리를 사용하면 approximateTravel, 기본 운영시간을 쓴 카드는 unverifiedHoursCardIds로 표시합니다.")
    @ApiResponse(responseCode = "201", description = "날짜별 방문과 제외 사유", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "ERR_VALIDATION · 후보 묶음 ID 형식 오류 또는 "
            + "출발지 포함 장소 수² + 여행 일수 × (후보 수 + 1)이 100,000 초과",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "401", description = "로그인 필요",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "403", description = "보드 참여, 온보딩 또는 CSRF 확인 실패",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "ERR_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "ERR_CANDIDATE_SET_STALE 또는 ERR_ITINERARY_STALE",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "422", description = "ERR_NO_FEASIBLE_PLAN 및 충돌 조건 ID 목록",
            content = @Content(schema = @Schema(implementation = PlanConflictResponse.class)))
    @ApiResponse(responseCode = "503", description = "ERR_ROUTING_UNAVAILABLE",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    ItineraryResponse calculate(@PathVariable long candidateSetId, @AuthenticationPrincipal AccountPrincipal account) {
        return service.calculate(candidateSetId, account.userId());
    }
}
