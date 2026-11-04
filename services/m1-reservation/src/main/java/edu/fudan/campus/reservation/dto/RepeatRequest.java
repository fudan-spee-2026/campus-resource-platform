package edu.fudan.campus.reservation.dto;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;

import java.time.LocalDate;

/** 再次预约请求（R1-06）：不传 date 则沿用原预约日期。 */
public record RepeatRequest(LocalDate date) {
}
