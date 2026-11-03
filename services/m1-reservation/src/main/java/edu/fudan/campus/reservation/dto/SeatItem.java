package edu.fudan.campus.reservation.dto;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 座位登记项（RD-02）。 */
public record SeatItem(@NotBlank @Size(max = 16) String seatNo, Boolean hasPower) {
}
