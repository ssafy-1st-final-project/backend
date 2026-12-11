package com.travelcanvas.backend;

import org.apache.ibatis.annotations.Select;
import org.mybatis.spring.SqlSessionTemplate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles({"local", "test-db"})
class MyBatisIntegrationTest {

    @Autowired
    private SqlSessionTemplate sqlSession;

    @Test
    void executesQueryThroughMyBatis() {
        sqlSession.getConfiguration().addMapper(DatabaseProbe.class);

        assertThat(sqlSession.getMapper(DatabaseProbe.class).ping()).isEqualTo(1);
    }

    interface DatabaseProbe {

        @Select("SELECT 1")
        int ping();
    }
}
