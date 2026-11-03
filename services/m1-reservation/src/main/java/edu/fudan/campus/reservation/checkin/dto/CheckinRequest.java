package edu.fudan.campus.reservation.checkin.dto;

import jakarta.validation.constraints.NotBlank;

/** 学生录码签到请求（R1-03，Web 端录码；二维码扫描归前端）。 */
public record CheckinRequest(@NotBlank String code) {
}
