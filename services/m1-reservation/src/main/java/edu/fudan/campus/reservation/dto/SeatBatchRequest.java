package edu.fudan.campus.reservation.dto;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;

import jakarta.validation.Valid;

import java.util.List;

/** 批量登记座位请求（RD-02）；重复编号幂等跳过。 */
public record SeatBatchRequest(@Valid List<SeatItem> seats) {
}
