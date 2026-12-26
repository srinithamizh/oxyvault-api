package in.srinithamizh.oxyvault.schedule;

import in.srinithamizh.oxyvault.exception.InsufficientSourceBalanceException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.*;
import org.springframework.scheduling.annotation.*;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;
import in.srinithamizh.oxyvault.service.AccountSubscriptions;
import in.srinithamizh.oxyvault.security.UserPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.*;

@Configuration
@EnableScheduling
@Profile("!test")
@RequiredArgsConstructor
class PostingTimer implements WebMvcConfigurer {
    private final PostingWorker worker;
    private final AccountSubscriptions clients;
    private final AtomicBoolean requested = new AtomicBoolean();

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(jakarta.servlet.http.HttpServletRequest request,
                                     jakarta.servlet.http.HttpServletResponse response, Object handler) {
                var auth = SecurityContextHolder.getContext().getAuthentication();
                if (auth != null && auth.getPrincipal() instanceof UserPrincipal) requested.set(true);
                return true;
            }
        });
    }

    @Scheduled(fixedDelay = 15000)
    public void poll() {
        if (requested.getAndSet(false) || clients.hasSubscribers()) worker.tick(Instant.now());
    }
}

@Component
@RequiredArgsConstructor
@Slf4j
public class PostingWorker {
    private final ScheduleRepository schedules;
    private final ScheduleService service;

    public void tick(Instant now) {
        for (var s : schedules.findTop100ByActiveTrueAndFailureIsNullAndNextRunLessThanEqualOrderByNextRun(now)) {
            try {
                service.run(s.ownerId, s.id, s.runId, now);
            } catch (RuntimeException ex) {
                // The posting transaction has rolled back. Persist the notification separately.
                String reason = ex instanceof InsufficientSourceBalanceException ? "Insufficient account balance."
                        : ex instanceof ResponseStatusException status && status.getReason() != null ? status.getReason()
                        : "Posting failed. Check the account and payment details.";
                log.warn("Scheduled posting failed schedule={} run={}", s.id, s.runId, ex);
                try {
                    service.fail(s.ownerId, s.id, s.runId, reason);
                } catch (RuntimeException failure) {
                    log.error("Could not persist schedule failure run={}", s.runId, failure);
                }
            }
        }
    }
}
