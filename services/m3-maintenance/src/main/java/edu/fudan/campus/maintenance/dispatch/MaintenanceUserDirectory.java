package edu.fudan.campus.maintenance.dispatch;

/**
 * Local boundary, not a confirmed M2 HTTP contract. A production adapter must check current
 * account status AND maintenance:work, and fail closed on unavailable/invalid responses.
 */
@FunctionalInterface
public interface MaintenanceUserDirectory {
    Eligibility checkWorker(String userId);

    record Eligibility(String userId, boolean active, boolean canWork) {
    }
}
