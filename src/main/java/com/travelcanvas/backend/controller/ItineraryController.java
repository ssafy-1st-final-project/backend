package com.travelcanvas.backend.controller;

import com.travelcanvas.backend.config.AccountPrincipal;
import com.travelcanvas.backend.exception.ApiError;
import com.travelcanvas.backend.exception.PlanConflictResponse;
import com.travelcanvas.backend.model.dto.itinerary.ItineraryConfirmationResponse;
import com.travelcanvas.backend.model.dto.itinerary.ItineraryHistoryResponse;
import com.travelcanvas.backend.model.dto.itinerary.ItineraryResponse;
import com.travelcanvas.backend.model.service.itinerary.ItineraryHistoryService;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@Tag(name = "여행 일정")
@ApiResponse(responseCode = "401", description = "로그인 필요",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
@ApiResponse(responseCode = "403", description = "보드 참여, 온보딩 또는 CSRF 확인 실패",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
@ApiResponse(responseCode = "404", description = "ERR_NOT_FOUND",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
public class ItineraryController {
    private final ItineraryService service;
    private final ItineraryHistoryService history;

    @GetMapping("/api/v1/boards/{boardId}/confirmed-itineraries")
    @Operation(summary = "보드의 일정 확정 이력", description = "최근 확정한 일정부터 반환합니다. "
            + "확정 시각이 없는 기존 일정은 마지막에 초안 생성 역순으로 표시합니다.")
    @ApiResponse(responseCode = "200", description = "확정 이력. 없으면 빈 목록", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "ERR_VALIDATION · 보드 ID 형식 오류",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    ItineraryHistoryResponse list(@PathVariable long boardId, @AuthenticationPrincipal AccountPrincipal account) {
        return history.history(boardId, account.userId());
    }

    @GetMapping("/api/v1/boards/{boardId}/confirmed-itineraries/{itineraryId}")
    @Operation(summary = "선택한 확정 일정 조회", description = "확정 당시 저장한 방문·제외 결과를 반환합니다.")
    @ApiResponse(responseCode = "200", description = "읽기 전용 확정 일정", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "ERR_VALIDATION · 보드 또는 일정 ID 형식 오류",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    ItineraryResponse detail(@PathVariable long boardId, @PathVariable long itineraryId,
                             @AuthenticationPrincipal AccountPrincipal account) {
        return history.detail(boardId, itineraryId, account.userId());
    }

    @SecurityRequirement(name = "csrfToken")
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
    @ApiResponse(responseCode = "409", description = "ERR_CANDIDATE_SET_STALE 또는 ERR_ITINERARY_STALE",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "422", description = "ERR_NO_FEASIBLE_PLAN 및 충돌 조건 ID 목록",
            content = @Content(schema = @Schema(implementation = PlanConflictResponse.class)))
    @ApiResponse(responseCode = "503", description = "ERR_ROUTING_UNAVAILABLE",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    ItineraryResponse calculate(@PathVariable long candidateSetId, @AuthenticationPrincipal AccountPrincipal account) {
        return service.calculate(candidateSetId, account.userId());
    }

    @SecurityRequirement(name = "csrfToken")
    @PostMapping(path = "/api/v1/itineraries/{itineraryId}/confirm", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "저장한 일정 초안 확정", description = "원본 카드가 바뀌거나 삭제돼도 초안을 그대로 확정합니다. "
            + "이미 확정한 일정은 같은 결과를 반환합니다.")
    @ApiResponse(responseCode = "200", description = "확정한 일정 ID와 상태", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "ERR_VALIDATION · 일정 ID 형식 오류",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "ERR_ITINERARY_STALE · 이전 버전에서 무효화된 초안",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    ItineraryConfirmationResponse confirm(@PathVariable long itineraryId,
                                          @AuthenticationPrincipal AccountPrincipal account) {
        return service.confirm(itineraryId, account.userId());
    }
}
