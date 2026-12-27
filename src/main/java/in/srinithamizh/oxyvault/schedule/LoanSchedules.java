package in.srinithamizh.oxyvault.schedule;

import in.srinithamizh.oxyvault.entity.Loan;
import in.srinithamizh.oxyvault.entity.Transaction;
import in.srinithamizh.oxyvault.enums.DebitKind;
import in.srinithamizh.oxyvault.repository.TransactionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import java.time.*;

import static in.srinithamizh.oxyvault.schedule.Schedule.Action.*;

@Component
@RequiredArgsConstructor
public class LoanSchedules {
    private final ScheduleRepository schedules;
    private final in.srinithamizh.oxyvault.audit.AuditLog audit;
    private final EventRepository history;
    private final TransactionRepository transactions;

    public void stopConfirmed(Loan loan, java.util.Set<java.util.UUID> confirmedRuns) {
        var linked = schedules.findByOwnerIdAndPlanLoanIdAndActiveTrue(loan.getUserId(), loan.getId());
        if (linked.size() != confirmedRuns.size() || linked.stream().anyMatch(s -> !confirmedRuns.contains(s.runId))) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,
                    "Linked schedules changed. Close this dialog and review them again.");
        }
        for (var schedule : linked) {
            history.save(new PostingEvent(schedule, "STOPPED", null));
            schedule.queue(null);
            audit.record(loan.getUserId(), in.srinithamizh.oxyvault.audit.AuditEntry.Area.SCHEDULES,
                    "Stopped linked schedule", schedule.id, schedule.plan.name());
        }
    }

    // Called under the owner lock in the transaction that records the movement.
    public void synchronize(Loan loan, ZoneId zone, Transaction movement) {
        boolean emi = !loan.getInstallments().isEmpty();
        if (!emi && (loan.getKind() == null || (!loan.getKind().fixedContribution() && loan.getKind() != DebitKind.CHIT))) return;
        var action = emi ? REPAYMENT : CONTRIBUTION;
        var existing = schedules.findByOwnerIdAndPlanLoanIdAndPlanActionAndActiveTrue(
                loan.getUserId(), loan.getId(), action);
        if (existing.isPresent()) {
            var s = existing.get();
            if (Boolean.TRUE.equals(s.automatic) && movement != null && s.expectedStep < loan.paymentStep()) {
                history.save(new PostingEvent(s, "ALREADY_PAID", movement.getId()));
                advance(s, loan);
            }
            return;
        }
        // Never restart a stopped plan or override a custom schedule.
        if (schedules.existsByOwnerIdAndPlanLoanIdAndPlanAction(loan.getUserId(), loan.getId(), action)) return;
        var due = nextDate(loan);
        if (due == null || due.isBefore(LocalDate.now(zone))) return;
        if (loan.getImportedContributions() == null && loan.getOpeningTransactionId() == null) return;
        var opening = loan.getImportedContributions() != null ? movement : transactions.findByIdAndUserId(loan.getOpeningTransactionId(), loan.getUserId()).orElse(null);
        if (opening == null) return;
        start(loan, zone, opening.getSource().getId(), opening.getPayment().getId());
    }

    public void start(Loan loan, ZoneId zone, java.util.UUID source, java.util.UUID method) {
        boolean emi = !loan.getInstallments().isEmpty();
        var action = emi ? REPAYMENT : CONTRIBUTION;
        var s = new Schedule();
        s.ownerId = loan.getUserId();
        s.automatic = true;
        var frequency = emi ? Schedule.Frequency.MONTHLY : Schedule.Frequency.valueOf(loan.getFrequency().name());
        var anchor = emi ? loan.getInstallments().getFirst().getDueDate() : loan.getStartDate();
        s.plan = new Schedule.Plan(loan.getName(), action, source, method,
                null, loan.getId(), null, null, anchor, null, LocalTime.of(9, 0), zone.getId(),
                frequency, 1, 1 << (anchor.getDayOfWeek().getValue() - 1));
        advance(s, loan);
        schedules.save(s);
    }

    // Keep the selected funding account, local time and any deliberately skipped dates.
    public void editInvestment(Loan loan, boolean reanchor, boolean termChanged) {
        for (var s : schedules.findByOwnerIdAndPlanLoanIdAndActiveTrue(loan.getUserId(), loan.getId())) {
            if (!Boolean.TRUE.equals(s.automatic)) {
                if (reanchor || termChanged) {
                    throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,
                            "Stop the linked custom schedule before changing investment dates or tenure.");
                }
                continue;
            }
            var due = nextDate(loan);
            if (due == null) {
                history.save(new PostingEvent(s, "STOPPED", null));
                s.queue(null);
                continue;
            }
            var p = s.plan;
            var anchor = loan.getStartDate();
            var amount = loan.getKind().fixedContribution() ? loan.getFirstContribution() : null;
            s.expectedStep = loan.paymentStep();
            s.plan = new Schedule.Plan(loan.getName() + " · Contribution " + (s.expectedStep + 2),
                    CONTRIBUTION, p.sourceId(), p.paymentId(), null, loan.getId(), amount, null,
                    anchor, null, p.localTime(), p.timeZone(), Schedule.Frequency.valueOf(loan.getFrequency().name()),
                    1, 1 << (anchor.getDayOfWeek().getValue() - 1));
            if (reanchor || (amount != null && (p.amount() == null || amount.compareTo(p.amount()) != 0))) {
                s.queue(reanchor ? due : s.dueDate);
                if (!s.nextRun.isAfter(Instant.now())) {
                    s.failure = "Review this due contribution after editing the investment.";
                    history.save(new PostingEvent(s, "FAILED", null));
                }
            }
        }
    }

    private LocalDate nextDate(Loan loan) {
        if (loan.getOutstanding().signum() <= 0) return null;
        int paid = loan.paymentStep();
        if (!loan.getInstallments().isEmpty()) {
            return paid < loan.getInstallments().size() ? loan.getInstallments().get(paid).getDueDate() : null;
        }
        return paid + 1 < loan.getContributionCount()
                ? loan.getFrequency().due(loan.getStartDate(), paid + 1) : null;
    }

    void advance(Schedule s, Loan loan) {
        s.expectedStep = loan.paymentStep();
        var due = nextDate(loan);
        if (due == null) {
            s.queue(null);
            return;
        }
        var p = s.plan;
        boolean emi = p.action() == REPAYMENT;
        var installment = emi ? loan.getInstallments().get(s.expectedStep) : null;
        var amount = emi ? installment.getPrincipal().add(installment.getInterest())
                : loan.getKind().fixedContribution() ? loan.getFirstContribution() : null;
        s.plan = new Schedule.Plan(loan.getName() + (emi ? " · EMI " : " · Contribution ")
                + (s.expectedStep + (emi ? 1 : 2)), p.action(), p.sourceId(), p.paymentId(), null,
                loan.getId(), amount, null, p.startDate(), null, p.localTime(), p.timeZone(),
                p.frequency(), 1, p.weekdays());
        // A skipped occurrence does not settle the underlying instalment.
        if (s.dueDate != null && !due.isAfter(s.dueDate)) due = p.after(s.dueDate);
        s.queue(due);
    }
}
