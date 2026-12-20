package edu.fudan.campus.common.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * {@link AuditLog} 的切面实现：业务方法成功返回后异步语义地写一条审计。
 *
 * <p>操作人取自请求属性 {@code userId}——各服务的 JWT 过滤器验签通过后
 * 需执行 {@code request.setAttribute("userId", principal.userId())}；
 * 无请求上下文（定时任务）时记为 {@code SYSTEM}。
 * 审计写入失败只影响审计本身，不阻断业务。
 */
@Aspect
public class AuditAspect {

    private final AuditWriter auditWriter;
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    public AuditAspect(AuditWriter auditWriter) {
        this.auditWriter = auditWriter;
    }

    @Around("@annotation(auditLog)")
    public Object around(ProceedingJoinPoint pjp, AuditLog auditLog) throws Throwable {
        Object result = pjp.proceed();
        try {
            auditWriter.write(new AuditRecord(
                    currentOperator(), auditLog.action(), auditLog.resourceType(), summarizeArgs(pjp)));
        } catch (Exception ignored) {
            // 审计失败不阻断业务
        }
        return result;
    }

    private String currentOperator() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes != null) {
            Object userId = attributes.getAttribute("userId", RequestAttributes.SCOPE_REQUEST);
            if (userId != null) {
                return userId.toString();
            }
        }
        return "SYSTEM";
    }

    private String summarizeArgs(ProceedingJoinPoint pjp) {
        try {
            return objectMapper.writeValueAsString(java.util.Map.of("argumentCount", pjp.getArgs().length));
        } catch (Exception e) {
            return null;
        }
    }
}
