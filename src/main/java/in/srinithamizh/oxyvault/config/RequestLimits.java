package in.srinithamizh.oxyvault.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.function.LongSupplier;
import java.util.concurrent.TimeUnit;
import java.util.Map;

/** Bounded, per-instance admission control before JWT parsing, password hashing and WebSocket upgrades. */
final class RequestLimits extends OncePerRequestFilter {
    private static final int MAX_BUCKETS = 50_000;
    private static final long WINDOW = TimeUnit.MINUTES.toNanos(1);
    private final LinkedHashMap<String, ArrayDeque<Long>> requests = new LinkedHashMap<>();
    private final LongSupplier ticker;
    private final Map<String, Integer> limits;

    RequestLimits(LongSupplier ticker, int login, int register, int availability, int socket) {
        this.ticker = ticker;
        limits = Map.of("/auth/login", login, "/auth/register", register,
                "/auth/validate-username", availability, "/changes/ws", socket,
                "/auth/reset-password", 10, "/transactions/import", 10);
        if (limits.values().stream().anyMatch(limit -> limit < 1)) {
            throw new IllegalArgumentException("Request limits must be positive");
        }
    }

    private synchronized int retryAfter(String key, int limit) {
        long now = ticker.getAsLong();
        // Buckets are ordered by last admission. Rejections never extend the wait.
        while (!requests.isEmpty() && now - requests.firstEntry().getValue().getLast() >= WINDOW) {
            requests.pollFirstEntry();
        }
        var times = requests.get(key);
        if (times == null) {
            if (requests.size() >= MAX_BUCKETS) {
                return secondsRemaining(now, requests.firstEntry().getValue().getLast());
            }
            times = new ArrayDeque<>();
        }
        while (!times.isEmpty() && now - times.getFirst() >= WINDOW) times.removeFirst();
        if (times.size() >= limit) return secondsRemaining(now, times.getFirst());
        times.addLast(now);
        requests.putLast(key, times);
        return 0;
    }

    private static int secondsRemaining(long now, long admitted) {
        return (int) Math.ceilDiv(WINDOW - (now - admitted), TimeUnit.SECONDS.toNanos(1));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getServletPath();
        if (path.isEmpty()) path = request.getRequestURI().substring(request.getContextPath().length());
        Integer limit = limits.get(path);
        if (limit != null && !"OPTIONS".equals(request.getMethod())) {
            int retry = retryAfter(path + "|" + request.getRemoteAddr(), limit);
            if (retry > 0) {
                response.setStatus(429);
                response.setHeader("Retry-After", Integer.toString(retry));
                response.setContentType("application/json");
                response.getWriter().write("{\"message\":\"Too many requests. Try again later.\"}");
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
