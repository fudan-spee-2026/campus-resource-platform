package edu.fudan.campus.reservation.dto;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;

import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;

/**
 * 创建预约请求（R1-02）。
 * 整点校验与服务端参数（≤max-hours）在 ReservationService 完成。
 */
public record ReservationCreateRequest(
        @NotNull Long seatId,
        @NotNull LocalDate date,
        @NotNull Integer startHour,
        @NotNull Integer endHour) {
}
