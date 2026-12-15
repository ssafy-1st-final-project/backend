package com.travelcanvas.backend.model.service.board;

import java.time.LocalDate;
import java.time.LocalTime;

import com.travelcanvas.backend.model.dao.BoardMapper;
import com.travelcanvas.backend.model.dto.board.CreateBoardRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles({"local", "test-db"})
class BoardServiceIntegrationTest {

    @Autowired private BoardService boards;
    @Autowired private JdbcTemplate jdbc;
    @MockitoSpyBean private BoardMapper mapper;

    @Test
    void rollsBackBoardWhenCreatorMembershipCannotBeSaved() {
        // 다른 통합 테스트와 DB를 공유할 수 있으므로 생성된 계정 ID를 사용한다.
        jdbc.update("""
                INSERT INTO user_account (provider, provider_user_id, nickname, onboarded)
                VALUES ('KAKAO', 'board-rollback', '생성 요청자', TRUE)
                """);
        long userId = jdbc.queryForObject("""
                SELECT user_id FROM user_account
                WHERE provider = 'KAKAO' AND provider_user_id = 'board-rollback'
                """, Long.class);
        doThrow(new DataIntegrityViolationException("생성자 추가 실패"))
                .when(mapper).insertCreator(anyLong(), eq(userId));
        var request = CreateBoardRequest.builder()
                .title("롤백 검증 보드")
                .startDate(LocalDate.of(2027, 1, 15))
                .endDate(LocalDate.of(2027, 1, 15))
                .dayStart(LocalTime.of(9, 0))
                .dayEnd(LocalTime.of(18, 0))
                .build();
        try {
            assertThatThrownBy(() -> boards.create(userId, request))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM board WHERE created_by_user_id = ?
                    """, Long.class, userId)).isZero();
        } finally {
            jdbc.update("DELETE FROM board WHERE created_by_user_id = ?", userId);
            jdbc.update("DELETE FROM user_account WHERE user_id = ?", userId);
        }
    }
}
