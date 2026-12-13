package com.travelcanvas.backend;

import com.travelcanvas.backend.model.dao.UserAccountMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles({"local", "test-db"})
class MyBatisIntegrationTest {

    @Autowired
    private UserAccountMapper accounts;

    @Test
    @Transactional
    void insertsAndReadsThroughXmlMapper() {
        accounts.insertLocalAccount("mapper_probe", "synthetic-hash", "매퍼 확인");
        assertThat(accounts.findActiveLocalCredentials("mapper_probe")).isNotNull();
    }
}
