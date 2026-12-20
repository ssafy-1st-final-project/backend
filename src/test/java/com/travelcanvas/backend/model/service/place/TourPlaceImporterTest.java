package com.travelcanvas.backend.model.service.place;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import com.travelcanvas.backend.model.dao.PlaceMapper;
import com.travelcanvas.backend.model.dao.PlaceMapper.TourPlace;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TourPlaceImporterTest {

    private final JsonMapper json = new JsonMapper();
    private final TourApiClient tourApi = mock(TourApiClient.class);
    private final PlaceMapper places = mock(PlaceMapper.class);
    private final TourPlaceImporter importer = new TourPlaceImporter(tourApi, places,
            TransactionOperations.withoutTransaction(), json, 1, "");

    @Test
    void mapsJejuPlacesAndPreservesOpeningHoursText() {
        listPlace("32", "101");
        listPlace("39", "102");
        listPlace("12", "103");
        when(tourApi.placeDetails("101", "32")).thenReturn(json.readTree("""
                {"checkintime":"16:00","checkouttime":"10:30"}
                """));
        when(tourApi.placeDetails("102", "39")).thenReturn(json.readTree("""
                {"opentimefood":"10:00~18:00","restdatefood":"화요일"}
                """));
        when(tourApi.placeDetails("103", "12")).thenReturn(json.readTree("{}"));

        importer.run(null);

        verify(places).upsertTourPlace(place("101", "32", null), null);
        verify(places).upsertTourPlace(place("102", "39", "10:00~18:00\n화요일"), null);
        verify(places).upsertTourPlace(place("103", "12", null), null);
    }

    @Test
    void keepsDatabaseUntouchedIfDetailsFail() {
        listPlace("32", "101");
        listPlace("39", "102");
        when(tourApi.placeDetails("102", "39")).thenThrow(new IllegalStateException());

        assertThrows(IllegalStateException.class, () -> importer.run(null));

        verifyNoInteractions(places);
    }

    @Test
    void importsFixedDatasetWithoutCallingTourApi(@TempDir Path directory) throws Exception {
        var path = Files.writeString(directory.resolve("places.json"), """
                [{"externalId":"103","name":"장소","address":"제주시","classification":"AB010100",
                  "contentTypeId":"12","latitude":33.5,"longitude":126.5,"openingHours":{}}]
                """);
        var datasetImporter = new TourPlaceImporter(tourApi, places,
                TransactionOperations.withoutTransaction(), json, 1, path.toString());

        datasetImporter.run(null);

        verify(places).upsertTourPlace(new TourPlace("103", "장소", "제주시", "AB010100", "12",
                new BigDecimal("33.5"), new BigDecimal("126.5"), null, json.createObjectNode()), "{}");
        verifyNoInteractions(tourApi);
    }

    @Test
    void rejectsDuplicateContentIdsBeforeWriting(@TempDir Path directory) throws Exception {
        var path = Files.writeString(directory.resolve("places.json"), """
                [{"externalId":"103"},{"externalId":"103"}]
                """);
        var datasetImporter = new TourPlaceImporter(tourApi, places,
                TransactionOperations.withoutTransaction(), json, 1, path.toString());

        assertThrows(IllegalStateException.class, () -> datasetImporter.run(null));

        verifyNoInteractions(tourApi, places);
    }

    private void listPlace(String type, String id) {
        var place = json.readTree("""
                {"contentid":"%s","title":"장소","addr1":"제주시","lclsSystm3":"AB010100",
                 "mapx":"126.5","mapy":"33.5"}
                """.formatted(id));
        when(tourApi.listJejuPlaces(type, 1)).thenReturn(Stream.of(place));
    }

    private TourPlace place(String id, String type, String hours) {
        return new TourPlace(id, "장소", "제주시", "AB010100", type,
                new BigDecimal("33.5"), new BigDecimal("126.5"), hours, null);
    }
}
