package com.travelcanvas.backend.model.service.place;

import com.travelcanvas.backend.model.dao.PlaceMapper;
import com.travelcanvas.backend.model.dto.place.PlaceOpeningHours;
import com.travelcanvas.backend.model.dto.place.PlaceSearchResponse;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class PlaceService {

    private static final int SEARCH_LIMIT = 20;

    private final PlaceMapper places;
    private final JsonMapper json;

    // 이름과 주소를 띄어쓰기와 무관하게 검색하며 입력이 비어 있으면 활성 장소 목록을 반환한다.
    public PlaceSearchResponse search(String keyword, String contentTypeId) {
        var matches = places.searchActive(keyword.replaceAll("(?U)\\s+", ""), contentTypeId.strip(), SEARCH_LIMIT);
        return PlaceSearchResponse.builder()
                .items(matches.stream().map(this::toItem).toList())
                .build();
    }

    /** 검색과 저장된 카드에 같은 운영시간 확인 상태를 반환한다. */
    public PlaceOpeningHours describeOpeningHours(String raw, String structured) {
        boolean unverified = structured == null || !OpeningHours.hasVerifiedWeek(json.readTree(structured));
        return PlaceOpeningHours.builder()
                .raw(raw)
                .unverified(unverified)
                .defaultStart(unverified ? OpeningHours.DEFAULT_WINDOW.start() : null)
                .defaultEnd(unverified ? OpeningHours.DEFAULT_WINDOW.end() : null)
                .build();
    }

    private PlaceSearchResponse.Item toItem(PlaceMapper.Place place) {
        return PlaceSearchResponse.Item.builder()
                .placeId(place.placeId())
                .name(place.name())
                .address(place.address())
                .openingHours(describeOpeningHours(place.openingHoursRaw(), place.openingHoursJson()))
                .build();
    }
}
