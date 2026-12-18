package com.travelcanvas.backend.model.dao;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface BoardMemberMapper {

    /** 활성 보드가 없으면 null, 활성 보드가 있으면 요청자의 참여 여부를 반환한다. */
    Boolean isMember(@Param("boardId") long boardId, @Param("userId") long userId);
}
