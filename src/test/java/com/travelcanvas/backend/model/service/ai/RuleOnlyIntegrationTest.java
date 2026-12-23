package com.travelcanvas.backend.model.service.ai;

import java.util.List;

import com.travelcanvas.backend.model.dao.ConstraintMapper;
import com.travelcanvas.backend.model.dao.ConstraintMapper.Item;
import com.travelcanvas.backend.model.dto.arrange.ArrangementRequest;
import com.travelcanvas.backend.model.dto.constraint.CreateCandidateSetRequest;
import com.travelcanvas.backend.model.service.arrange.ArrangementService;
import com.travelcanvas.backend.model.service.constraint.ConstraintService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {"AI_PAID_CALLS_ENABLED=false", "OPENAI_API_KEY=mock-only"})
@ActiveProfiles({"local", "test-db"})
@Transactional
class RuleOnlyIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JsonMapper json;
    @Autowired private ArrangementService arrangements;
    @Autowired private ConstraintService constraints;
    @Autowired private ConstraintMapper mapper;

    @BeforeEach
    void prepare() {
        jdbc.update("""
                INSERT INTO user_account (user_id, provider, provider_user_id, nickname, onboarded)
                VALUES (611, 'KAKAO', '61101', '여행자', TRUE)
                """);
        jdbc.update("""
                INSERT INTO board (board_id, title, start_date, end_date, day_start, day_end, invite_token)
                VALUES (612, '제주', '2027-01-15', '2027-01-16', '09:00', '21:00', 'rule-only')
                """);
        jdbc.update("INSERT INTO member (member_id, board_id, user_id, alias) VALUES (613, 612, 611, 'M1')");
        jdbc.update("""
                INSERT INTO card (card_id, board_id, author_member_id, category, name_desc, pos_x, pos_y)
                VALUES (614, 612, 613, '쇼핑', '애월에서 첫날 꼭 2시간 구경', 0, 0)
                """);
    }

    private long selectLocatedCard() {
        jdbc.update("""
                INSERT INTO place (place_id, external_id, name, lat, lng)
                VALUES (615, 'rule-only-market', '애월 시장', 33.46, 126.32)
                """);
        jdbc.update("UPDATE card SET place_id = 615 WHERE card_id = 614");
        var request = CreateCandidateSetRequest.builder().cardIds(List.of(json.readTree("614"))).build();
        return constraints.create(612, 611, request).candidateSetId();
    }

    @Test
    void textDoesNotTriggerInterpretationOrReserveCostWhenPaidCallsAreOff() {
        var preview = arrangements.preview(612, 611, ArrangementRequest.builder().axis("REGION").build());
        assertThat(preview.mode()).isEqualTo("RULE_ONLY");
        assertThat(preview.reason()).isEqualTo("AI_DISABLED");
        assertThat(preview.items().getFirst().region().key()).isEqualTo("UNCLASSIFIED");
        assertThat(preview.items().getFirst().theme().origin()).isEqualTo("RULE");
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM arrangement WHERE arrangement_id = ? AND model IS NULL AND prompt_hash IS NULL
                """, Long.class, preview.arrangementId())).isOne();

        var result = constraints.interpret(selectLocatedCard(), 611);
        assertThat(result.mode()).isEqualTo("RULE_ONLY");
        assertThat(result.reason()).isEqualTo("AI_DISABLED");
        assertThat(result.constraints()).singleElement().satisfies(condition -> {
            assertThat(condition.origin()).isEqualTo("CATEGORY_RULE");
            assertThat(condition.type()).isEqualTo("DURATION");
            assertThat(condition.params()).containsEntry("minutes", 45);
            assertThat(condition.sourceSpan()).isNull();
        });
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_call_log WHERE board_id = 612", Long.class)).isZero();
    }

    @Test
    void disablingPaidCallsKeepsTheUsersDisabledStayAndDiscardsOldAutomaticConditions() {
        long setId = selectLocatedCard();
        mapper.insertConditions(setId, List.of(
                new Item(null, 614, "MUST_VISIT", "{}", "꼭", "LLM", true),
                new Item(null, 614, "DURATION", "{\"minutes\":120}", "2시간", "USER", false)));

        var result = constraints.interpret(setId, 611);
        assertThat(result.reason()).isEqualTo("AI_DISABLED");
        assertThat(result.constraints()).singleElement().satisfies(condition -> {
            assertThat(condition.origin()).isEqualTo("USER");
            assertThat(condition.enabled()).isFalse();
            assertThat(condition.params()).containsEntry("minutes", 120);
            assertThat(condition.sourceSpan()).isEqualTo("2시간");
        });
    }
}
