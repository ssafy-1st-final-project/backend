package com.travelcanvas.backend.model.dto.board;

import java.time.LocalDate;
import java.time.LocalTime;

import lombok.Builder;

@Builder
public record CreateBoardRequest(String title, LocalDate startDate, LocalDate endDate,
                                 LocalTime dayStart, LocalTime dayEnd, Long lodgingPlaceId) {
}
