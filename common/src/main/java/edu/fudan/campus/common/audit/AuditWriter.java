package edu.fudan.campus.common.audit;

/**
 * 审计落库接口：各服务提供自己的实现（写入各自数据库的 {@code audit_log} 表），
 * 并与 {@link AuditAspect} 一同注册为 Spring Bean。
 */
@FunctionalInterface
public interface AuditWriter {

    /**
     * 写入一条审计记录。实现方自行决定同步或异步落库；
     * 抛出的异常会被 {@link AuditAspect} 吞掉，不影响业务主流程。
     */
    void write(AuditRecord record);
}
