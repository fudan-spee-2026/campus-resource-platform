package edu.fudan.campus.reservation.seat.dto;

import edu.fudan.campus.reservation.seat.Seat;

/**
 * 座位响应。
 */
public record SeatResponse(
        Long id,
        Long roomId,
        String seatNo,
        Boolean hasPower,
        Integer status) {

    public static SeatResponse from(Seat seat) {
        return new SeatResponse(seat.getId(), seat.getRoomId(), seat.getSeatNo(),
                seat.getHasPower(), seat.getStatus());
    }
}
