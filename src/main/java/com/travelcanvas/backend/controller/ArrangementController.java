package com.travelcanvas.backend.controller;

import com.travelcanvas.backend.config.AccountPrincipal;
import com.travelcanvas.backend.model.dto.arrange.ArrangementApplyResponse;
import com.travelcanvas.backend.model.dto.arrange.ArrangementRequest;
import com.travelcanvas.backend.model.dto.arrange.ArrangementResponse;
import com.travelcanvas.backend.model.service.arrange.ArrangementService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "AI 정리")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ArrangementController {
    private final ArrangementService arrangements;

    @PostMapping(path = "/api/v1/boards/{boardId}/arrangements", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "AI 정리 미리보기", description = "권역 또는 테마 기준으로 분류와 목표 좌표를 제안합니다. 실제 카드는 이동하지 않습니다.")
    ArrangementResponse preview(@PathVariable long boardId, @AuthenticationPrincipal AccountPrincipal account,
                                @RequestBody ArrangementRequest request) {
        return arrangements.preview(boardId, account.userId(), request.axis());
    }

    @PostMapping("/api/v1/arrangements/{arrangementId}/apply")
    @Operation(summary = "AI 정리 적용", description = "요청자의 미리보기를 적용하고 버전이 바뀐 카드를 건너뜁니다.")
    ArrangementApplyResponse apply(@PathVariable long arrangementId,
                                   @AuthenticationPrincipal AccountPrincipal account) {
        return arrangements.apply(arrangementId, account.userId());
    }
}
