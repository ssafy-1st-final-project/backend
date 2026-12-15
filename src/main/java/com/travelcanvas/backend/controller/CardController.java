package com.travelcanvas.backend.controller;

import com.travelcanvas.backend.config.AccountPrincipal;
import com.travelcanvas.backend.model.dto.board.BoardDetailResponse;
import com.travelcanvas.backend.model.dto.card.CreateCardRequest;
import com.travelcanvas.backend.model.service.board.BoardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/v1/boards/{boardId}/cards", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "보드 카드")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class CardController {

    private final BoardService boards;

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "보드 카드 추가", description = "카테고리가 필수이며, 저장된 카드는 보드 상세에서 조회할 수 있습니다.")
    @ApiResponse(responseCode = "201", description = "저장한 카드", useReturnTypeSchema = true)
    BoardDetailResponse.Card create(@PathVariable long boardId, @AuthenticationPrincipal AccountPrincipal account,
                                    @RequestBody CreateCardRequest request) {
        return boards.addCard(boardId, account.userId(), request);
    }
}
