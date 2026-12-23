package com.travelcanvas.backend.controller;

import com.travelcanvas.backend.config.AccountPrincipal;
import com.travelcanvas.backend.exception.ApiError;
import com.travelcanvas.backend.model.dto.constraint.CandidateSetResponse;
import com.travelcanvas.backend.model.dto.constraint.ConstraintResponse;
import com.travelcanvas.backend.model.dto.constraint.CreateCandidateSetRequest;
import com.travelcanvas.backend.model.dto.constraint.InterpretationResponse;
import com.travelcanvas.backend.model.dto.constraint.UpdateConstraintRequest;
import com.travelcanvas.backend.model.dto.constraint.UpdateRequiredVisitRequest;
import com.travelcanvas.backend.model.service.constraint.ConstraintService;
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
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping(path = "/api/v1", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "일정 후보와 조건")
@SecurityRequirement(name = "csrfToken")
@ApiResponse(responseCode = "401", description = "로그인 필요",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
@ApiResponse(responseCode = "403", description = "보드 참여, 온보딩 또는 CSRF 확인 실패",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
@ApiResponse(responseCode = "404", description = "ERR_NOT_FOUND",
        content = @Content(schema = @Schema(implementation = ApiError.class)))
public class ConstraintController {
    private final ConstraintService service;

    @PostMapping(path = "/boards/{boardId}/candidate-sets", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "숙소를 제외한 일정 후보 저장", description = "저장 시점의 카테고리·이름·설명·장소를 복사합니다. "
            + "이후 원본 변경이나 삭제는 저장된 후보와 일정에 영향을 주지 않습니다.")
    @ApiResponse(responseCode = "201", description = "후보 묶음과 저장한 카드 정보, 위치 없는 카드 목록",
            useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "ERR_INVALID_CANDIDATE",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    CandidateSetResponse create(@PathVariable long boardId, @AuthenticationPrincipal AccountPrincipal account,
                                @RequestBody CreateCandidateSetRequest request) {
        return service.create(boardId, account.userId(), request);
    }

    @PostMapping("/candidate-sets/{candidateSetId}/constraints")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "후보 조건 해석", description = "위치가 지정된 후보만 모델에 전달합니다. "
            + "위치가 없는 후보도 기본 체류시간과 유효한 사용자 수정을 유지합니다. "
            + "근거가 사라진 수정은 이력에만 남깁니다. 규칙 모드에서도 사용자 수정이 우선합니다.")
    @ApiResponse(responseCode = "201", description = "해석 결과 또는 카테고리 기본값", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "ERR_VALIDATION",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "ERR_CANDIDATE_SET_STALE",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    InterpretationResponse interpret(@PathVariable long candidateSetId,
                                     @AuthenticationPrincipal AccountPrincipal account) {
        return service.interpret(candidateSetId, account.userId());
    }

    @PatchMapping(path = "/constraints/{constraintId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "조건 활성화 변경 또는 시간대·날짜·체류시간 수정",
            description = "체류시간은 분 단위로 저장합니다. 설명에서 해석한 체류시간을 끄면 "
                    + "일정 계산에 카테고리 기본값을 사용합니다.")
    @ApiResponse(responseCode = "200", description = "수정한 조건", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "ERR_VALIDATION",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "ERR_CANDIDATE_SET_STALE",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    ConstraintResponse update(@PathVariable long constraintId, @AuthenticationPrincipal AccountPrincipal account,
                              @RequestBody UpdateConstraintRequest request) {
        return service.update(constraintId, account.userId(), request);
    }

    @PatchMapping(path = "/candidate-sets/{candidateSetId}/candidates/{cardId}/required-visit",
            consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "후보의 필수 방문 여부 저장", description = "해석 제안이 없어도 사용자가 지정할 수 있습니다.")
    @ApiResponse(responseCode = "200", description = "저장한 필수 방문 조건", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "ERR_VALIDATION",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "ERR_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "ERR_CANDIDATE_SET_STALE",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    ConstraintResponse updateRequiredVisit(@PathVariable long candidateSetId, @PathVariable long cardId,
                                           @AuthenticationPrincipal AccountPrincipal account,
                                           @RequestBody UpdateRequiredVisitRequest request) {
        return service.updateRequiredVisit(candidateSetId, cardId, account.userId(), request);
    }

    @PatchMapping(path = "/candidate-sets/{candidateSetId}/candidates/{cardId}/conditions/{type}",
            consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "후보에 시간대·날짜·체류시간 직접 지정", description = "제안이 없는 조건을 params로 저장합니다.")
    @ApiResponse(responseCode = "200", description = "저장한 조건", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "ERR_VALIDATION",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "ERR_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "ERR_CANDIDATE_SET_STALE",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    ConstraintResponse setCandidateCondition(@PathVariable long candidateSetId, @PathVariable long cardId,
                                             @PathVariable String type,
                                             @AuthenticationPrincipal AccountPrincipal account,
                                             @RequestBody UpdateConstraintRequest request) {
        return service.setCandidateCondition(candidateSetId, cardId, type, account.userId(), request);
    }
}
