package edu.fudan.campus.reservation.dto;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;

import jakarta.validation.constraints.NotBlank;

/** 学生录码签到请求（R1-03，Web 端录码；二维码扫描归前端）。 */
public record CheckinRequest(@NotBlank String code) {
}
