package edu.fudan.campus.reservation.mapper;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 座位表 Mapper。
 */
@Mapper
public interface SeatMapper extends BaseMapper<Seat> {
}
