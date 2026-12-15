package com.travelcanvas.backend.controller;

import java.net.URI;

import com.travelcanvas.backend.config.AccountPrincipal;
import com.travelcanvas.backend.model.dto.board.BoardDetailResponse;
import com.travelcanvas.backend.model.dto.board.BoardListResponse;
import com.travelcanvas.backend.model.dto.board.CreateBoardRequest;
import com.travelcanvas.backend.model.dto.board.CreateBoardResponse;
import com.travelcanvas.backend.model.service.board.BoardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/v1", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "여행 보드")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class BoardController {

    private final BoardService boards;

    @PostMapping(path = "/boards", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "여행 보드 생성", description = "제주 여행 보드를 만들고 생성자를 첫 멤버로 등록합니다.")
    @ApiResponse(responseCode = "201", description = "생성된 보드 ID와 초대 토큰", useReturnTypeSchema = true)
    ResponseEntity<CreateBoardResponse> create(@AuthenticationPrincipal AccountPrincipal account,
                                               @RequestBody CreateBoardRequest request) {
        var created = boards.create(account.userId(), request);
        return ResponseEntity.created(URI.create("/api/v1/boards/" + created.boardId())).body(created);
    }

    @GetMapping("/me/boards")
    @Operation(summary = "내 보드 목록 조회", description = "내가 만든 보드와 참여한 보드를 최근 수정순으로 조회합니다.")
    BoardListResponse list(@AuthenticationPrincipal AccountPrincipal account) {
        return boards.findMyBoards(account.userId());
    }

    @GetMapping("/boards/{boardId}")
    @Operation(summary = "여행 보드 상세 조회", description = "보드 멤버에게 보드 정보, 멤버와 활성 카드를 반환합니다.")
    BoardDetailResponse detail(@PathVariable long boardId, @AuthenticationPrincipal AccountPrincipal account) {
        return boards.getDetail(boardId, account.userId());
    }
}
