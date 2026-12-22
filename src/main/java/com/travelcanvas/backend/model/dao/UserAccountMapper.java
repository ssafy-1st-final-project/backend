package com.travelcanvas.backend.model.dao;

import java.time.LocalDateTime;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface UserAccountMapper {

    void insertLocalAccount(@Param("loginId") String loginId, @Param("passwordHash") String passwordHash,
                            @Param("nickname") String nickname);

    LocalCredentials findActiveLocalCredentials(@Param("loginId") String loginId);

    Long findKakaoUserId(@Param("providerUserId") String providerUserId);

    void insertKakaoAccount(@Param("providerUserId") String providerUserId, @Param("nickname") String nickname);

    int recordLogin(@Param("userId") long userId);

    Account findActiveAccount(@Param("userId") long userId);

    Boolean findActiveOnboardingStatus(@Param("userId") long userId);

    void finishOnboarding(@Param("userId") long userId, @Param("nickname") String nickname);

    void updateNickname(@Param("userId") long userId, @Param("nickname") String nickname);

    WithdrawalAccount findWithdrawalAccount(@Param("userId") long userId);

    int deactivate(@Param("userId") long userId);

    record WithdrawalAccount(String provider, String passwordHash, String providerUserId) {
        @Override
        public String toString() {
            return "WithdrawalAccount";
        }
    }

    record LocalCredentials(long userId, String passwordHash) {
    }

    record Account(long userId, String provider, String loginId, String nickname,
                   LocalDateTime createdAt, boolean onboarded, boolean developer, int profileColor) {
    }
}
