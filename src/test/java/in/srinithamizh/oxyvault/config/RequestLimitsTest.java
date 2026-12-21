package in.srinithamizh.oxyvault.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RequestLimitsTest {
    private final AtomicLong millis = new AtomicLong(59_900);
    private final RequestLimits filter = new RequestLimits(
            () -> TimeUnit.MILLISECONDS.toNanos(millis.get()), 2, 1, 60, 30);

    private MockHttpServletResponse send(String path, String ip) throws Exception {
        var request = new MockHttpServletRequest("POST", path);
        request.setRemoteAddr(ip);
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> response.setStatus(204));
        return response;
    }

    @Test
    void windowRollsAcrossMinuteBoundaryAndRejectionsDoNotExtendIt() throws Exception {
        String ip = "192.0.2.1";
        assertEquals(204, send("/auth/login", ip).getStatus());
        millis.set(60_100);
        assertEquals(204, send("/auth/login", ip).getStatus());
        var rejected = send("/auth/login", ip);
        assertEquals(429, rejected.getStatus());
        assertEquals("60", rejected.getHeader("Retry-After"));
        assertEquals(204, send("/auth/register", ip).getStatus());
        assertEquals(204, send("/auth/login", "192.0.2.2").getStatus());
        millis.set(119_899);
        assertEquals("1", send("/auth/login", ip).getHeader("Retry-After"));
        millis.incrementAndGet();
        assertEquals(204, send("/auth/login", ip).getStatus());
        assertEquals(429, send("/auth/login", ip).getStatus());
        millis.set(120_100);
        assertEquals(204, send("/auth/register", ip).getStatus());
        assertEquals(204, send("/auth/login", ip).getStatus());
    }

    @Test
    void concurrentRequestsCannotConsumeTheSameSlotTwice() {
        long admitted = IntStream.range(0, 12).parallel().filter(i -> {
            try {
                return send("/auth/register", "192.0.2.1").getStatus() == 204;
            } catch (Exception failure) {
                throw new AssertionError(failure);
            }
        }).count();
        assertEquals(1, admitted);
    }
}
