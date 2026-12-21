package com.travelcanvas.backend.model.service.itinerary;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import com.travelcanvas.backend.exception.ConstraintException;
import com.travelcanvas.backend.exception.ConstraintException.Reason;
import com.travelcanvas.backend.model.dao.BoardMemberMapper;
import com.travelcanvas.backend.model.dao.ItineraryMapper;
import com.travelcanvas.backend.model.dto.itinerary.ItineraryHistoryResponse;
import com.travelcanvas.backend.model.dto.itinerary.ItineraryResponse;
import com.travelcanvas.backend.model.dto.itinerary.ItineraryResponse.CardSnapshot;
import com.travelcanvas.backend.model.dto.itinerary.ItineraryResponse.Day;
import com.travelcanvas.backend.model.dto.itinerary.ItineraryResponse.Exclusion;
import com.travelcanvas.backend.model.dto.itinerary.ItineraryResponse.Score;
import com.travelcanvas.backend.model.dto.itinerary.ItineraryResponse.Stop;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ItineraryHistoryService {
    private static final TypeReference<List<Long>> CARD_IDS = new TypeReference<>() {};

    private final BoardMemberMapper members;
    private final ItineraryMapper mapper;
    private final JsonMapper json;

    /** 보드에서 확정한 일정만 최신 확정 순으로 보여 준다. */
    public ItineraryHistoryResponse history(long boardId, long userId) {
        requireMember(boardId, userId);
        var items = mapper.confirmedHistory(boardId).stream().map(row -> ItineraryHistoryResponse.Item.builder()
                .itineraryId(row.itineraryId()).confirmedAt(row.confirmedAt()).createdAt(row.createdAt())
                .visitCount(row.visitCount()).excludedCount(row.excludedCount()).build()).toList();
        return ItineraryHistoryResponse.builder().items(items).build();
    }

    /** 당시 저장한 일정과 카드 정보를 읽어 원본 변경 후에도 같은 결과를 반환한다. */
    public ItineraryResponse detail(long boardId, long itineraryId, long userId) {
        requireMember(boardId, userId);
        var saved = mapper.confirmed(boardId, itineraryId);
        if (saved == null) {
            throw new ConstraintException(Reason.NOT_FOUND, "확정한 일정을 찾을 수 없습니다.");
        }
        var stops = new HashMap<Integer, List<Stop>>();
        for (var row : mapper.stops(itineraryId)) {
            stops.computeIfAbsent(row.dayNo(), key -> new ArrayList<>()).add(Stop.builder()
                    .cardId(row.cardId()).cardSnapshot(json.readValue(row.snapshot(), CardSnapshot.class))
                    .arriveAt(row.arrival()).departAt(row.departure()).travelMin(row.travel()).build());
        }
        var days = mapper.days(itineraryId).stream().map(row -> Day.builder()
                .dayNo(row.dayNo()).date(row.date()).returnTravelMin(row.returnTravelMin())
                .stops(stops.getOrDefault(row.dayNo(), List.of())).build()).toList();
        var exclusions = mapper.exclusions(itineraryId).stream().map(row -> Exclusion.builder()
                .cardId(row.cardId()).cardSnapshot(json.readValue(row.snapshot(), CardSnapshot.class))
                .reasonCode(row.reason()).text(row.text()).build()).toList();
        var score = Score.builder().hard(saved.hard()).medium(saved.medium()).soft(saved.soft()).build();
        return ItineraryResponse.builder().itineraryId(itineraryId).status("CONFIRMED").score(score)
                .approximateTravel(saved.approximate()).days(days).exclusions(exclusions)
                .unverifiedHoursCardIds(saved.unverifiedHours() == null
                        ? List.of() : json.readValue(saved.unverifiedHours(), CARD_IDS)).build();
    }

    private void requireMember(long boardId, long userId) {
        var member = members.isMember(boardId, userId);
        if (member == null) {
            throw new ConstraintException(Reason.NOT_FOUND, "보드를 찾을 수 없습니다.");
        }
        if (!member) {
            throw new ConstraintException(Reason.BOARD_FORBIDDEN, "보드 멤버만 확정한 일정을 볼 수 있습니다.");
        }
    }
}
