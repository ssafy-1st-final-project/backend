package com.travelcanvas.backend.model.dao;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface UserAccountMapper {

    @Insert("""
            INSERT INTO user_account (provider, login_id, password_hash, nickname, onboarded)
            VALUES ('LOCAL', #{loginId}, #{passwordHash}, #{nickname}, TRUE)
            """)
    void insertLocalAccount(@Param("loginId") String loginId, @Param("passwordHash") String passwordHash,
                            @Param("nickname") String nickname);

    @Select("""
            SELECT user_id, password_hash FROM user_account
            WHERE provider = 'LOCAL' AND login_id = #{loginId} AND deleted_at IS NULL
            """)
    LocalCredentials findActiveLocalCredentials(@Param("loginId") String loginId);

    @Update("""
            UPDATE user_account SET last_login_at = CURRENT_TIMESTAMP
            WHERE user_id = #{userId} AND deleted_at IS NULL
            """)
    int recordLogin(@Param("userId") long userId);

    record LocalCredentials(long userId, String passwordHash) {
    }
}
