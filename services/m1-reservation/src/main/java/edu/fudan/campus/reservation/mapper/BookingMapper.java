package edu.fudan.campus.reservation.mapper;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/** Booking Mapper。 */
@Mapper
public interface BookingMapper extends BaseMapper<Booking> {
}
