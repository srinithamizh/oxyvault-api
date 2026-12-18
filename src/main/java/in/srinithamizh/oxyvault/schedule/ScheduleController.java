package in.srinithamizh.oxyvault.schedule;

import in.srinithamizh.oxyvault.security.UserPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequestMapping("/schedules")
@RequiredArgsConstructor
class ScheduleController {
    private final ScheduleService service;
    private final in.srinithamizh.oxyvault.repository.LoanRepository loans;
    private final ScheduleRepository schedules;
    private final EventRepository events;

    record Overview(List<Schedule> active, List<PostingEvent> history) {}
    record Alerts(List<Schedule> failures, UUID latest) {}
    enum Decision { RETRY, SKIP }
    record Resolution(@NotNull UUID runId, @NotNull Decision decision, UUID sourceId, UUID paymentId,
                      @Positive @Digits(integer=14, fraction=2) java.math.BigDecimal amount) {}

    @GetMapping
    Overview list(@AuthenticationPrincipal UserPrincipal user) {
        var active = schedules.findByOwnerIdAndActiveTrueOrderByNextRun(user.getId());
        var kinds = loans.kindsFor(user.getId(), active.stream().map(s -> s.plan.loanId())
                .filter(Objects::nonNull).distinct().toList());
        active.forEach(s -> {
            if (s.plan.loanId() != null) s.investmentKind = kinds.get(s.plan.loanId());
        });
        return new Overview(active,
                events.findTop50ByOwnerIdOrderByRecordedDesc(user.getId()));
    }

    @GetMapping("/notifications")
    Alerts alerts(@AuthenticationPrincipal UserPrincipal user) {
        return new Alerts(schedules.findByOwnerIdAndFailureIsNotNullOrderByNextRun(user.getId()),
                events.findFirstByOwnerIdOrderByRecordedDesc(user.getId()).map(PostingEvent::getId).orElse(null));
    }

    @PostMapping
    Schedule create(@AuthenticationPrincipal UserPrincipal user, @Valid @RequestBody Schedule.Plan plan) {
        return service.create(user.getId(), plan);
    }

    record Edit(@NotNull UUID runId, @Valid @NotNull Schedule.Plan plan) {}

    @PutMapping("/{id}")
    Schedule edit(@AuthenticationPrincipal UserPrincipal user, @PathVariable UUID id,
                  @Valid @RequestBody Edit edit) {
        return service.edit(user.getId(), id, edit.runId(), edit.plan());
    }

    @DeleteMapping("/{id}")
    void stop(@AuthenticationPrincipal UserPrincipal user, @PathVariable UUID id) {
        service.stop(user.getId(), id);
    }

    @PostMapping("/{id}/resolve")
    void resolve(@AuthenticationPrincipal UserPrincipal user, @PathVariable UUID id,
                 @Valid @RequestBody Resolution request) {
        service.resolve(user.getId(), id, request.runId(), request.decision() == Decision.SKIP,
                request.sourceId(), request.paymentId(), request.amount());
    }
}
