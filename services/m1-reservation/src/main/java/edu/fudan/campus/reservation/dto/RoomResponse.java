package edu.fudan.campus.reservation.dto;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;


import java.time.LocalTime;

/**
 * 教室响应。
 */
public record RoomResponse(
        Long id,
        String name,
        String building,
        String department,
        LocalTime openTime,
        LocalTime closeTime,
        Integer status) {

    public static RoomResponse from(Room room) {
        return new RoomResponse(room.getId(), room.getName(), room.getBuilding(),
                room.getDepartment(), room.getOpenTime(), room.getCloseTime(), room.getStatus());
    }
}
