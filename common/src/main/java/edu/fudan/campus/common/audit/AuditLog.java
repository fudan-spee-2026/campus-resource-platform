package edu.fudan.campus.common.audit;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 操作审计注解（RD-07）：标注在需要留痕的写操作方法上。
 *
 * <p>各服务实现 {@link AuditWriter} 并注册 {@link AuditAspect} 为 Bean 后，
 * 本注解即生效；审计记录写入各服务自己数据库的 {@code audit_log} 表。
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface AuditLog {

    /** 动作标识，全大写下划线，如 {@code BOOKING_CREATE}、{@code APPROVAL_PASS}。 */
    String action();

    /** 资源类型，小写单数，如 {@code booking}、{@code repair_order}；可空。 */
    String resourceType() default "";
}
