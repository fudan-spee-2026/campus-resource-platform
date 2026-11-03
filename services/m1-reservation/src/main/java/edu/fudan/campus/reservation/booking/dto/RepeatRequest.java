package edu.fudan.campus.reservation.booking.dto;

import java.time.LocalDate;

/** 再次预约请求（R1-06）：不传 date 则沿用原预约日期。 */
public record RepeatRequest(LocalDate date) {
}
