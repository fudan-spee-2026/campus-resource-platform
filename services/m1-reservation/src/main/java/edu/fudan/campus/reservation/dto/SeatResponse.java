package edu.fudan.campus.reservation.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import edu.fudan.campus.reservation.entity.Seat;

/** status 表示座位是否启用，unavailableReason 只描述查询时段的限制。 */
public record SeatResponse(
        Long id,
        Long roomId,
        String seatNo,
        Boolean hasPower,
        Integer status,
        @JsonInclude(JsonInclude.Include.NON_NULL) UnavailableReason unavailableReason) {

    public enum UnavailableReason { RESERVED, ROOM_BLOCKED, MAINTENANCE }

    public static SeatResponse from(Seat seat) {
        return from(seat, null);
    }

    public static SeatResponse from(Seat seat, UnavailableReason reason) {
        return new SeatResponse(seat.getId(), seat.getRoomId(), seat.getSeatNo(),
                seat.getHasPower(), seat.getStatus(), reason);
    }
}
