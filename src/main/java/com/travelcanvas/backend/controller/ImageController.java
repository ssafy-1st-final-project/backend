package com.travelcanvas.backend.controller;

import java.net.URI;

import com.travelcanvas.backend.config.AccountPrincipal;
import com.travelcanvas.backend.exception.ImageException;
import com.travelcanvas.backend.exception.ImageException.Reason;
import com.travelcanvas.backend.model.dto.image.ImageResponse;
import com.travelcanvas.backend.model.service.ImageService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "보드 이미지")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ImageController {

    private final ImageService images;

    @PostMapping(path = "/boards/{boardId}/images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "스크린샷 업로드", description = "file 필드에 5MB 이하 PNG·JPEG·WebP 한 장만 보내세요.")
    @ApiResponse(responseCode = "201", description = "조회할 이미지 ID와 URL", useReturnTypeSchema = true)
    ResponseEntity<ImageResponse> upload(@PathVariable long boardId,
                                         @AuthenticationPrincipal AccountPrincipal account,
                                         @RequestPart("file") MultipartFile file,
                                         MultipartHttpServletRequest request) {
        // 단일 MultipartFile 바인딩은 같은 이름으로 보낸 두 번째 파일을 무시한다.
        if (request.getMultiFileMap().size() != 1 || request.getFiles("file").size() != 1) {
            throw new ImageException(Reason.INVALID_FILE_COUNT);
        }
        String id = images.upload(boardId, account.userId(), file);
        String url = "/api/v1/images/" + id;
        return ResponseEntity.created(URI.create(url))
                .body(ImageResponse.builder().imageId(id).imageUrl(url).build());
    }

    @GetMapping(path = "/images/{imageId}", produces = {"image/png", "image/jpeg", "image/webp"})
    @Operation(summary = "보드 참여자 전용 스크린샷 조회")
    ResponseEntity<byte[]> get(@PathVariable String imageId, @AuthenticationPrincipal AccountPrincipal account) {
        var image = images.load(imageId, account.userId());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType(image.contentType()))
                .body(image.bytes());
    }
}
