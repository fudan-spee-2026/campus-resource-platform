package edu.fudan.campus.reservation.dto;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;

import java.time.LocalTime;

/**
 * 教室维护请求（RD-01）：字段全部可选，仅更新非空项。
 * TODO(C08)：department 将迁移为 departmentCode（待 M2 权威代码清单）。
 */
public record RoomUpdateRequest(
        String building,
        String department,
        LocalTime openTime,
        LocalTime closeTime,
        Integer status) {
}
