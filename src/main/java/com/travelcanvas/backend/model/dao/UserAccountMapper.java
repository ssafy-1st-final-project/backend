package com.travelcanvas.backend.model.dao;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface UserAccountMapper {

    void insertLocalAccount(@Param("loginId") String loginId, @Param("passwordHash") String passwordHash,
                            @Param("nickname") String nickname);

    LocalCredentials findActiveLocalCredentials(@Param("loginId") String loginId);

    int recordLogin(@Param("userId") long userId);

    record LocalCredentials(long userId, String passwordHash) {
    }
}
