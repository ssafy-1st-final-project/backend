package com.travelcanvas.backend.model.dto.board;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

import com.travelcanvas.backend.model.dto.place.PlaceOpeningHours;
import lombok.Builder;

@Builder
public record BoardDetailResponse(long boardId, String title, String region, LocalDate startDate, LocalDate endDate,
                                  LocalTime dayStart, LocalTime dayEnd, Long lodgingPlaceId, String lodgingName,
                                  LocalDateTime createdAt, LocalDateTime updatedAt, long myMemberId, List<Member> members,
                                  List<Card> cards) {

    @Builder
    public record Member(long memberId, String nickname, String role, int profileColor) {
    }

    @Builder
    public record Card(long cardId, long authorMemberId, String category, String nameDesc, String imageUrl,
                       Long placeId, String placeName, String placeAddress, PlaceOpeningHours openingHours,
                       int posX, int posY, int version) {
    }
}
