package com.travelcanvas.backend.model.service.itinerary;

import java.time.LocalDate;
import java.time.LocalTime;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class OpeningHoursTest {
    @Test
    void onlyMissingHoursWithinTheTripRequireANotice() {
        var json = new JsonMapper();
        var monday = LocalDate.of(2027, 1, 18);
        String source = """
                {"MONDAY":[{"start":"10:00","end":"18:00"}],"2027-01-19":[],
                 "WEDNESDAY":[{"start":"13:00","end":"13:00"}]}
                """;
        assertThat(OpeningHours.read(json, source, monday, 2).unverified()).isFalse();
        assertThat(OpeningHours.read(json, source, monday, 3).unverified()).isTrue();
    }

    @Test
    void distinguishesClosuresFromMissingHoursAndSortsSplitShifts() {
        var monday = LocalDate.of(2027, 1, 18);
        var hours = OpeningHours.read(new JsonMapper(), """
                {"MONDAY":[{"start":"10:00","end":"18:00"}],"2027-01-18":[],
                 "TUESDAY":[{"start":"14:00","end":"16:00"},{"start":"09:30","end":"12:00"}],
                 "WEDNESDAY":[{"start":"bad","end":"12:00"}]}
                """, monday, 4);
        assertThat(hours.unverified()).isTrue();
        assertThat(hours.hours().get(monday)).isEmpty();
        assertThat(hours.hours().get(monday.plusDays(1)).getFirst().start()).isEqualTo(LocalTime.of(9, 30));
        assertThat(hours.hours().get(monday.plusDays(2))).isEqualTo(hours.hours().get(monday.plusDays(3)));
        assertThat(hours.hours().get(monday.plusDays(3)).getFirst().end()).isEqualTo(LocalTime.of(18, 0));
    }
}
