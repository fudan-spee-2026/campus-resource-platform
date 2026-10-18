package edu.fudan.campus.reservation.room;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 教室表 Mapper（MyBatis-Plus BaseMapper 提供基础 CRUD）。
 */
@Mapper
public interface RoomMapper extends BaseMapper<Room> {
}
