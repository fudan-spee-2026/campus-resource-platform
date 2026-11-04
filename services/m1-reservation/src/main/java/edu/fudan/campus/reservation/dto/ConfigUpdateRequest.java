package edu.fudan.campus.reservation.dto;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;

import jakarta.validation.constraints.NotBlank;

/** 参数调整请求（任务书"参数可调"）。 */
public record ConfigUpdateRequest(@NotBlank String value) {
}
