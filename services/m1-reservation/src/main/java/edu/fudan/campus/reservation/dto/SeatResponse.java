package edu.fudan.campus.reservation.dto;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;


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
