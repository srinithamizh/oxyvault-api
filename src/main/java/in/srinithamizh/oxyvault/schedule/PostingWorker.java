package in.srinithamizh.oxyvault.schedule;

import in.srinithamizh.oxyvault.exception.InsufficientSourceBalanceException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.*;
import org.springframework.scheduling.annotation.*;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import java.time.Instant;

@Configuration
@EnableScheduling
@Profile("!test")
class PostingTimer {}

@Component
@RequiredArgsConstructor
@Slf4j
public class PostingWorker {
    private final ScheduleRepository schedules;
    private final ScheduleService service;

    @Scheduled(fixedDelay = 5000)
    public void poll() {
        tick(Instant.now());
    }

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
