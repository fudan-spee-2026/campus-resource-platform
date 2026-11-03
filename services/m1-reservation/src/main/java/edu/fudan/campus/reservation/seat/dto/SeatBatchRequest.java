package edu.fudan.campus.reservation.seat.dto;

import jakarta.validation.Valid;

import java.util.List;

/** 批量登记座位请求（RD-02）；重复编号幂等跳过。 */
public record SeatBatchRequest(@Valid List<SeatItem> seats) {
}
