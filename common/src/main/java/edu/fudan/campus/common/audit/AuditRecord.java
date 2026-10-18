package edu.fudan.campus.common.audit;

/**
 * 一次被审计操作的载体，由各服务的 {@link AuditWriter} 实现落库到自己的
 * {@code audit_log} 表（见各服务 {@code V1__init.sql}）。
 */
public class AuditRecord {

    private final String operatorId;
    private final String action;
    private final String resourceType;
    private final String detail;

    public AuditRecord(String operatorId, String action, String resourceType, String detail) {
        this.operatorId = operatorId;
        this.action = action;
        this.resourceType = resourceType;
        this.detail = detail;
    }

    /** 操作人用户 ID；无请求上下文（定时任务等）时为 {@code SYSTEM}。 */
    public String getOperatorId() {
        return operatorId;
    }

    public String getAction() {
        return action;
    }

    public String getResourceType() {
        return resourceType;
    }

    /** 方法入参摘要（JSON），序列化失败或无参时为 {@code null}。 */
    public String getDetail() {
        return detail;
    }
}
