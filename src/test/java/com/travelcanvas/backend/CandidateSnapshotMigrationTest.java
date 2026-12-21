package com.travelcanvas.backend;

import java.sql.SQLException;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

class CandidateSnapshotMigrationTest {
    @Test
    void upgradesExistingCandidatesWithoutLosingConditionsOrRevivingStaleDrafts() throws SQLException {
        var dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL");
        // Flyway와 JdbcTemplate이 연결을 교체하는 동안에도 같은 인메모리 DB를 유지한다.
        try (var connection = dataSource.getConnection()) {
            Flyway.configure().dataSource(dataSource).target("11").load().migrate();
            var jdbc = new JdbcTemplate(dataSource);
            seedPreviousVersion(jdbc);
            Flyway.configure().dataSource(dataSource).target("12").load().migrate();

            jdbc.update("UPDATE place SET name = '바뀐 장소명' WHERE place_id = 3");
            jdbc.update("DELETE FROM card WHERE board_id = 1");
            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM candidate_item WHERE candidate_set_id = 6 AND card_id = 4
                      AND category = '관광지' AND name_desc = '꼭 방문' AND place_id = 3 AND place_name = '해안 산책로'
                    """, Integer.class)).isOne();
            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM candidate_item WHERE candidate_set_id = 6 AND card_id = 5
                      AND category = '기타' AND name_desc IS NULL AND place_id IS NULL AND place_name IS NULL
                    """, Integer.class)).isOne();
            assertThat(jdbc.queryForObject("SELECT status FROM itinerary", String.class)).isEqualTo("STALE");
            assertThat(jdbc.queryForObject("SELECT type FROM constraint_item", String.class)).isEqualTo("MUST_VISIT");

            jdbc.update("DELETE FROM candidate_set WHERE candidate_set_id = 6");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM candidate_item", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM constraint_item", Integer.class)).isZero();
        }
    }

    private void seedPreviousVersion(JdbcTemplate jdbc) {
        jdbc.update("""
                INSERT INTO board (board_id, title, start_date, end_date, day_start, day_end, invite_token)
                VALUES (1, '제주', '2027-01-15', '2027-01-16', '09:00', '19:00', 'candidate-snapshot')
                """);
        jdbc.update("INSERT INTO member (member_id, board_id, alias) VALUES (2, 1, 'M1')");
        jdbc.update("""
                INSERT INTO place (place_id, external_id, name, lat, lng)
                VALUES (3, 'snapshot-place', '해안 산책로', 33.5, 126.5)
                """);
        jdbc.update("""
                INSERT INTO card (card_id, board_id, author_member_id, category, name_desc, place_id, pos_x, pos_y)
                VALUES (4, 1, 2, '관광지', '꼭 방문', 3, 0, 0), (5, 1, 2, '기타', NULL, NULL, 1, 1)
                """);
        jdbc.update("INSERT INTO candidate_set (candidate_set_id, board_id, created_by) VALUES (6, 1, 2)");
        jdbc.update("INSERT INTO candidate_item (candidate_set_id, card_id) VALUES (6, 4), (6, 5)");
        jdbc.update("""
                INSERT INTO constraint_item (candidate_set_id, card_id, type, params_json, origin)
                VALUES (6, 4, 'MUST_VISIT', '{}' FORMAT JSON, 'USER')
                """);
        jdbc.update("""
                INSERT INTO itinerary (candidate_set_id, status, hard_score, medium_score, soft_score)
                VALUES (6, 'STALE', 0, 0, 0)
                """);
    }
}
