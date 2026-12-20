package edu.fudan.campus.common.space;

import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;
import java.time.LocalTime;

public record Space(Long id, String name, String building, String department, LocalTime openTime,
                    LocalTime closeTime, int status, long version) {
    public Space {
        name = name == null ? "" : name.trim();
        building = building == null ? "" : building.trim();
        department = department == null ? "" : department.trim();
        if (name.isBlank() || building.isBlank() || name.length() > 64 || building.length() > 64
                || department.length() > 64 || status < 0 || status > 1 || version < 0
                || openTime == null || closeTime == null || openTime.toSecondOfDay() % 3600 != 0
                || closeTime.toSecondOfDay() % 3600 != 0
                || (!closeTime.equals(LocalTime.MIDNIGHT) && !openTime.isBefore(closeTime)))
            throw new BusinessException(CommonErrorCode.BAD_REQUEST, "教室信息或开放时段无效");
    }

    public boolean available(String dept, int start, int end) {
        return status == 1 && (department.isEmpty() || department.equals(dept))
                && start >= openTime.getHour() && end <= (closeTime.getHour() == 0 ? 24 : closeTime.getHour());
    }
}
