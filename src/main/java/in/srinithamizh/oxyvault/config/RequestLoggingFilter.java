package in.srinithamizh.oxyvault.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.slf4j.event.Level;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RequestLoggingFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        long start = System.nanoTime();
        String id = UUID.randomUUID().toString();
        response.setHeader("X-Request-Id", id);
        try (var ignored = MDC.putCloseable("requestId", id)) {
            boolean completed = false;
            try {
                chain.doFilter(request, response);
                completed = true;
            } catch (ServletException | IOException | RuntimeException ex) {
                log.error("Request failed before completion exception={}", ex.getClass().getName());
                throw ex;
            } finally {
                int status = completed ? response.getStatus() : 500;
                Level level = status >= 500 ? Level.ERROR : status >= 400 ? Level.WARN : Level.DEBUG;
                log.atLevel(level).log("method={} route={} status={} durationMs={}",
                        request.getMethod(), route(request), status,
                        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
            }
        }
    }

    private static String route(HttpServletRequest request) {
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        if (pattern != null) return pattern.toString();
        // Security may reject the request before MVC resolves a route. Avoid logging arbitrary paths.
        return switch (request.getRequestURI()) {
            case "/transactions", "/profile", "/payments", "/sources", "/categories",
                 "/auth/login", "/auth/register", "/auth/logout" -> request.getRequestURI();
            default -> "unmapped";
        };
    }
}
