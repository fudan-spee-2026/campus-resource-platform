package edu.fudan.campus.common.audit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AuditAspectTest {

    private final List<AuditRecord> sink = new ArrayList<>();

    /** 模拟各服务的 JWT 过滤器：验签后把 userId 放入请求属性。 */
    private static void loginAs(String userId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute("userId", userId);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    static class BookingService {

        @AuditLog(action = "BOOKING_CREATE", resourceType = "booking")
        public String create(String seatId) {
            return "created:" + seatId;
        }

        @AuditLog(action = "ROOM_DISABLE", resourceType = "room")
        public void disable(Long roomId) {
            throw new IllegalStateException("房间不存在");
        }
    }

    private BookingService proxied() {
        AspectJProxyFactory factory = new AspectJProxyFactory(new BookingService());
        factory.addAspect(new AuditAspect(sink::add));
        return factory.getProxy();
    }

    @Test
    void writesAuditWithOperatorFromRequestContext() {
        loginAs("u9");
        BookingService service = proxied();

        String result = service.create("S-101");

        assertEquals("created:S-101", result);
        assertEquals(1, sink.size());
        AuditRecord record = sink.get(0);
        assertEquals("u9", record.getOperatorId());
        assertEquals("BOOKING_CREATE", record.getAction());
        assertEquals("booking", record.getResourceType());
    }

    @Test
    void recordsSystemOperatorWhenNoRequestContext() {
        RequestContextHolder.resetRequestAttributes();

        proxied().create("S-102");

        assertEquals("SYSTEM", sink.get(0).getOperatorId());
    }

    @Test
    void doesNotWriteAuditWhenBusinessFails() {
        loginAs("u9");

        assertThrows(IllegalStateException.class, () -> proxied().disable(7L));
        assertEquals(0, sink.size());
    }

    @Test
    void auditWriterFailureDoesNotBreakBusiness() {
        AspectJProxyFactory factory = new AspectJProxyFactory(new BookingService());
        factory.addAspect(new AuditAspect(record -> {
            throw new RuntimeException("audit sink down");
        }));
        BookingService service = factory.getProxy();

        assertEquals("created:S-103", service.create("S-103"));
    }
}
