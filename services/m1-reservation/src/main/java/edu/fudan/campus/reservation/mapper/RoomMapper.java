package edu.fudan.campus.reservation.mapper;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 教室表 Mapper（MyBatis-Plus BaseMapper 提供基础 CRUD）。
 */
@Mapper
public interface RoomMapper extends BaseMapper<Room> {
    @org.apache.ibatis.annotations.Select("SELECT * FROM room WHERE id=#{id} FOR UPDATE")
    Room lock(long id);
}
