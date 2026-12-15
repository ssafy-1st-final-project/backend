package com.travelcanvas.backend.model.service.place;

import com.travelcanvas.backend.model.dao.PlaceMapper;
import com.travelcanvas.backend.model.dto.place.PlaceSearchResponse;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class PlaceService {

    private static final int SEARCH_LIMIT = 20;

    private final PlaceMapper places;

    // 이름과 주소를 띄어쓰기와 무관하게 검색하며 입력이 비어 있으면 활성 장소 목록을 반환한다.
    public PlaceSearchResponse search(String keyword, String contentTypeId) {
        var matches = places.searchActive(keyword.replaceAll("(?U)\\s+", ""), contentTypeId.strip(), SEARCH_LIMIT);
        return PlaceSearchResponse.builder()
                .items(matches.stream().map(PlaceService::toItem).toList())
                .build();
    }

    private static PlaceSearchResponse.Item toItem(PlaceMapper.Place place) {
        return PlaceSearchResponse.Item.builder()
                .placeId(place.placeId())
                .name(place.name())
                .address(place.address())
                .build();
    }
}
