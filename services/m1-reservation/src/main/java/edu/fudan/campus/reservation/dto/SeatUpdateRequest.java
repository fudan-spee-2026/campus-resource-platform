package edu.fudan.campus.reservation.dto;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;

/** 座位维护请求（RD-02）：插座标记/停启用，可选字段。 */
public record SeatUpdateRequest(Boolean hasPower, Integer status) {
}
