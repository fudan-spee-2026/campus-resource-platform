package edu.fudan.campus.reservation.checkin.dto;

import edu.fudan.campus.reservation.checkin.CheckinCode;

import java.time.LocalDateTime;

/** 教室大屏当前签到码（R1-03 展示，轮询刷新）。 */
public record CheckinCodeResponse(
        Long roomId, String code, LocalDateTime validFrom, LocalDateTime validTo) {

    public static CheckinCodeResponse from(CheckinCode code) {
        return new CheckinCodeResponse(code.getRoomId(), code.getCode(),
                code.getValidFrom(), code.getValidTo());
    }
}
