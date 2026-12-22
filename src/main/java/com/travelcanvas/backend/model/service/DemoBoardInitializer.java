package com.travelcanvas.backend.model.service;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.travelcanvas.backend.model.dao.DemoBoardMapper;
import com.travelcanvas.backend.model.dao.DemoBoardMapper.NewDeveloper;
import com.travelcanvas.backend.model.dao.PlaceMapper.TourPlace;
import com.travelcanvas.backend.model.dto.board.CreateBoardRequest;
import com.travelcanvas.backend.model.dto.card.CreateCardRequest;
import com.travelcanvas.backend.model.service.benchmark.DevDataset;
import com.travelcanvas.backend.model.service.board.BoardService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnWebApplication
@ConditionalOnProperty(name = "travel-canvas.demo.enabled", havingValue = "true")
class DemoBoardInitializer implements ApplicationRunner {
    private final Environment env;
    private final TransactionOperations transactions;
    private final BCryptPasswordEncoder encoder;
    private final DemoBoardMapper mapper;
    private final DevDataset dataset;
    private final BoardService boards;
    private final ImageService images;
    private final JsonMapper json;

    /** 시연 준비가 실패해도 기존 여행 서비스는 기동하고, 미완성 계정과 보드는 남기지 않는다. */
    @Override
    public void run(ApplicationArguments args) {
        var loginId = AccountInput.canonicalLoginId(env.getProperty("DEMO_LOGIN_ID", "example_dev"));
        var password = env.getProperty("DEMO_PASSWORD");
        if (loginId == null || !AccountInput.validRegistrationPassword(password) || password.isBlank()) {
            log.warn("시연 준비를 건너뜁니다. DEMO_LOGIN_ID와 DEMO_PASSWORD의 가입 조건을 확인하세요.");
            return;
        }
        try {
            transactions.executeWithoutResult(status -> createOnce(loginId, password));
        } catch (RuntimeException failure) {
            log.error("시연 계정과 보드를 준비하지 못했습니다. 원인 유형 {}", failure.getClass().getSimpleName());
        }
    }

    private void createOnce(String loginId, String password) {
        if (mapper.loginIdExists(loginId)) {
            log.info("이미 사용된 시연 아이디입니다. 기존 계정과 보드를 유지합니다.");
            return;
        }
        var account = new NewDeveloper(loginId, encoder.encode(password));
        try {
            mapper.insertDeveloper(account);
        } catch (DuplicateKeyException concurrentSignup) {
            // 다른 인스턴스의 초기화나 일반 가입이 먼저 끝났으면 그 계정에는 아무것도 쓰지 않는다.
            return;
        }
        var scenario = dataset.scenario("dev01");
        var trip = scenario.trip();
        var places = readPlaces();
        long userId = account.getUserId();
        long boardId = boards.create(userId, CreateBoardRequest.builder().title(scenario.title())
                .startDate(trip.startDate()).endDate(trip.startDate().plusDays(trip.dayCount() - 1L))
                .dayStart(trip.activity().start()).dayEnd(trip.activity().end())
                .lodgingPlaceId(placeId(places, trip.lodgingId())).build()).boardId();
        // 첫 줄은 dev01에서 고른 다섯 후보다. 후보 선택과 조건 분석은 시연자가 직접 시작한다.
        for (int index = 0; index < scenario.cards().size(); index++) {
            var card = scenario.cards().get(index);
            // 원본 예시의 카드 번호를 사용해 DB에서 발급받은 번호나 배치 순서와 분리한다.
            var photo = new ClassPathResource("demo/dev01/" + card.cardId() + ".jpg");
            boards.addCard(boardId, userId, CreateCardRequest.builder()
                    .category(card.category()).nameDesc(card.nameDesc())
                    .imageId(images.importPhoto(boardId, userId, photo))
                    .placeId(card.placeId() == null ? null : placeId(places, card.placeId()))
                    .posX(16 + index % 5 * 248).posY(16 + index / 5 * 292).build());
        }
    }

    /** 합성 예시의 장소 번호는 TourAPI 콘텐츠 ID다. 기존 장소의 이름·운영시간은 보존한다. */
    private long placeId(Map<String, TourPlace> places, long externalId) {
        String key = Long.toString(externalId);
        Long existing = mapper.findPlaceId(key);
        if (existing != null) {
            return existing;
        }
        var place = places.get(key);
        if (place == null) {
            throw new IllegalStateException("시연에 필요한 장소가 고정 목록에 없습니다.");
        }
        var hours = place.openingHours();
        mapper.insertPlace(place, hours == null || hours.isNull() ? null : hours.toString());
        return mapper.findPlaceId(key);
    }

    private Map<String, TourPlace> readPlaces() {
        var places = new HashMap<String, TourPlace>();
        for (String file : List.of("jeju-places.json", "jeju-lodgings.json")) {
            try (var input = new ClassPathResource("eval/datasets/" + file).getInputStream()) {
                var data = json.readValue(input, new TypeReference<List<TourPlace>>() { });
                data.forEach(place -> places.put(place.externalId(), place));
            } catch (IOException failure) {
                throw new IllegalStateException("시연 장소 목록을 읽지 못했습니다.", failure);
            }
        }
        return places;
    }
}
