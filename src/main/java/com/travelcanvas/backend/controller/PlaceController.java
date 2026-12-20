package com.travelcanvas.backend.controller;

import com.travelcanvas.backend.model.dto.place.PlaceSearchResponse;
import com.travelcanvas.backend.model.service.place.PlaceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/v1/places", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "장소")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class PlaceController {

    private final PlaceService places;

    @GetMapping
    @Operation(summary = "제주 장소 검색", description = "활성 장소의 이름과 주소를 검색하고 운영시간을 함께 반환합니다.")
    PlaceSearchResponse search(
            @Parameter(description = "장소 이름 또는 주소의 일부") @RequestParam(defaultValue = "") String keyword,
            @Parameter(description = "TourAPI 콘텐츠 유형 코드 (숙박은 32)")
            @RequestParam(defaultValue = "") String contentTypeId) {
        return places.search(keyword, contentTypeId);
    }
}
