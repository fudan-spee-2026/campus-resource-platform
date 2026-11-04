package edu.fudan.campus.maintenance.repair;

import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;

public record WorkOrderQuery(Scope scope, WorkOrderStatus status, Long roomId, int page, int size) {
    public enum Scope { SELF, ASSIGNED, ALL }

    public WorkOrderQuery {
        scope = scope == null ? Scope.SELF : scope;
        if (page < 1 || size < 1 || size > 100 || (roomId != null && roomId <= 0)) {
            throw new BusinessException(CommonErrorCode.BAD_REQUEST);
        }
    }

    public long offset() {
        return ((long) page - 1) * size;
    }
}
