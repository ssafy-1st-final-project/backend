package com.travelcanvas.backend.controller;

import com.travelcanvas.backend.config.AccountPrincipal;
import com.travelcanvas.backend.exception.ApiError;
import com.travelcanvas.backend.model.dto.board.BoardDetailResponse;
import com.travelcanvas.backend.model.dto.card.CreateCardRequest;
import com.travelcanvas.backend.model.dto.card.UpdateCardRequest;
import com.travelcanvas.backend.model.service.board.BoardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/v1", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "보드 카드")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class CardController {

    private final BoardService boards;

    @PostMapping(path = "/boards/{boardId}/cards", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "보드 카드 추가", description = "카테고리가 필수이며, 저장된 카드는 보드 상세에서 조회할 수 있습니다.")
    @ApiResponse(responseCode = "201", description = "저장한 카드", useReturnTypeSchema = true)
    BoardDetailResponse.Card create(@PathVariable long boardId, @AuthenticationPrincipal AccountPrincipal account,
                                    @RequestBody CreateCardRequest request) {
        return boards.addCard(boardId, account.userId(), request);
    }

    @PatchMapping(path = "/cards/{cardId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "보드 카드 수정·이동", description = "현재 버전과 수정할 필드를 보내면 새 버전의 카드가 반환됩니다.")
    @ApiResponse(responseCode = "200", description = "수정한 카드", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "카테고리 또는 카드 입력 오류",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "401", description = "ERR_UNAUTHENTICATED",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "403", description = "보드 참여, 온보딩 또는 CSRF 확인 실패",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "ERR_NOT_FOUND",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "ERR_CARD_VERSION",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    BoardDetailResponse.Card update(@PathVariable long cardId, @AuthenticationPrincipal AccountPrincipal account,
                                    @RequestBody UpdateCardRequest request) {
        return boards.updateCard(cardId, account.userId(), request);
    }

    @DeleteMapping("/cards/{cardId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "보드 카드 삭제", description = "보드 상세와 새 후보 선택에서 제외합니다. 이미 저장한 후보와 일정은 유지합니다.")
    @ApiResponse(responseCode = "204", description = "카드 삭제 완료")
    @ApiResponse(responseCode = "401", description = "ERR_UNAUTHENTICATED",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "403", description = "보드 참여, 온보딩 또는 CSRF 확인 실패",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "카드가 없거나 이미 삭제됨",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    void delete(@PathVariable long cardId, @AuthenticationPrincipal AccountPrincipal account) {
        boards.deleteCard(cardId, account.userId());
    }
}
