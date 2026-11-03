package edu.fudan.campus.reservation.seat.dto;

/** 座位维护请求（RD-02）：插座标记/停启用，可选字段。 */
public record SeatUpdateRequest(Boolean hasPower, Integer status) {
}
