package edu.fudan.campus.reservation.dto;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalTime;

/**
 * 教室登记请求。
 */
public record RoomCreateRequest(
        @NotBlank @Size(max = 64) String name,
        @NotBlank @Size(max = 64) String building,
        /** 院系；空表示全校开放 */
        @Size(max = 64) String department,
        @NotNull LocalTime openTime,
        @NotNull LocalTime closeTime) {
}
