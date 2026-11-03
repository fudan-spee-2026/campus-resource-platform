package edu.fudan.campus.reservation.seat.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 座位登记项（RD-02）。 */
public record SeatItem(@NotBlank @Size(max = 16) String seatNo, Boolean hasPower) {
}
