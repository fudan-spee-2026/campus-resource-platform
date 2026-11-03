package edu.fudan.campus.reservation.config.dto;

import jakarta.validation.constraints.NotBlank;

/** 参数调整请求（任务书"参数可调"）。 */
public record ConfigUpdateRequest(@NotBlank String value) {
}
