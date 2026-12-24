package edu.fudan.campus.reservation.dto;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;


import java.time.LocalDate;
import java.time.LocalDateTime;

/** 预约响应。 */
public record ReservationResponse(
        Long id,
        Long seatId,
        Long roomId,
        String roomName,
        String seatNo,
        LocalDate date,
        Integer startHour,
        Integer endHour,
        Integer status,
        LocalDateTime checkinTime,
        LocalDateTime checkoutTime,
        String cancelReason,
        LocalDateTime createdAt) {

    public static ReservationResponse from(Booking booking, String roomName, String seatNo) {
        return new ReservationResponse(booking.getId(), booking.getSeatId(), booking.getRoomId(),
                roomName, seatNo, booking.getDate(), booking.getStartHour(), booking.getEndHour(),
                booking.getStatus(), booking.getCheckinTime(), booking.getCheckoutTime(), booking.getCancelReason(),
                booking.getCreatedAt());
    }
}
