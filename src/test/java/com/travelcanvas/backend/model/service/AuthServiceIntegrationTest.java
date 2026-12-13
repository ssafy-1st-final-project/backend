package com.travelcanvas.backend.model.service;

import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.travelcanvas.backend.exception.AuthException;
import com.travelcanvas.backend.model.dao.UserAccountMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles({"local", "test-db"})
class AuthServiceIntegrationTest {

    @Autowired
    private AuthService authService;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoSpyBean
    private UserAccountMapper accounts;

    @Test
    void rollsBackNewKakaoAccountWhenLoginCannotBeRecorded() {
        doReturn(0).when(accounts).recordLogin(anyLong());

        assertThatThrownBy(() -> authService.loginWithKakao("9101", "테스트"))
                .isInstanceOf(AuthException.class)
                .hasMessage("ERR_UNAUTHENTICATED");

        assertThat(accounts.findKakaoUserId("9101")).isNull();
    }

    @Test
    void concurrentFirstKakaoLoginsReuseOneAccount() throws Exception {
        var simultaneousStart = new CyclicBarrier(2);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> {
                simultaneousStart.await(5, TimeUnit.SECONDS);
                return authService.loginWithKakao("9102", "테스트");
            });
            var second = executor.submit(() -> {
                simultaneousStart.await(5, TimeUnit.SECONDS);
                return authService.loginWithKakao("9102", "테스트");
            });

            assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(second.get(10, TimeUnit.SECONDS));
            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM user_account
                    WHERE provider = 'KAKAO' AND provider_user_id = ?
                    """, Integer.class, "9102")).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }
}
