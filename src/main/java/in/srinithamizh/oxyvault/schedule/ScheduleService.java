package in.srinithamizh.oxyvault.schedule;

import in.srinithamizh.oxyvault.audit.AuditLog;
import in.srinithamizh.oxyvault.audit.AuditEntry.Area;
import in.srinithamizh.oxyvault.dto.*;
import in.srinithamizh.oxyvault.entity.*;
import in.srinithamizh.oxyvault.enums.*;
import in.srinithamizh.oxyvault.enums.Currency;
import in.srinithamizh.oxyvault.repository.*;
import in.srinithamizh.oxyvault.service.*;
import jakarta.persistence.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;
import java.util.UUID;

import static in.srinithamizh.oxyvault.schedule.Schedule.Action.*;
import static in.srinithamizh.oxyvault.schedule.Schedule.Frequency.*;
import static org.springframework.http.HttpStatus.*;

@Service
@Transactional
@RequiredArgsConstructor
public class ScheduleService {
    private final AuditLog audit;
    private final FinanceChanges changes;
    private final ScheduleRepository schedules;
    private final EventRepository events;
    private final SourceRepository sources;
    private final CategoryRepository categories;
    private final PaymentMethodRepository methods;
    private final LoanRepository loans;
    private final LoanService lending;
    private final LoanSchedules automatic;
    private final TransactionService transactions;
    private final EntityManager em;

    private static void require(boolean condition, String reason) {
        if (!condition) throw new ResponseStatusException(BAD_REQUEST, reason);
    }

    private Loan linked(Schedule s) {
        em.find(User.class, s.ownerId, LockModeType.PESSIMISTIC_WRITE);
        var loan = loans.findByIdAndUserId(s.plan.loanId(), s.ownerId)
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Credit or debit not found."));
        loan.loadHistory();
        return loan;
    }

    public Schedule create(UUID owner, Schedule.Plan p) {
        changes.mark(owner);
        var s = new Schedule();
        s.ownerId = owner;
        configure(s, p);
        schedules.save(s);
        audit.record(owner, Area.SCHEDULES, "Created schedule", s.id, s.plan.name());
        return s;
    }

    public Schedule edit(UUID owner, UUID id, UUID runId, Schedule.Plan p) {
        changes.mark(owner);
        var s = lock(owner, id);
        if (!s.active || s.failure != null || !s.runId.equals(runId)) {
            throw new ResponseStatusException(CONFLICT, "Schedule changed. Refresh and reopen it before editing.");
        }
        configure(s, p);
        events.save(new PostingEvent(s, "EDITED", null));
        audit.record(owner, Area.SCHEDULES, "Updated schedule", s.id, s.plan.name());
        return s;
    }

    private void configure(Schedule s, Schedule.Plan p) {
        UUID owner = s.ownerId;
        var previous = s.plan;
        boolean automatic = Boolean.TRUE.equals(s.automatic);
        if (automatic) {
            require(previous.action() == p.action() && previous.loanId().equals(p.loanId()),
                    "An automatic schedule must stay linked to its original plan.");
        }
        try {
            ZoneId.of(p.timeZone());
        } catch (DateTimeException e) {
            throw new ResponseStatusException(BAD_REQUEST, "Invalid time zone.");
        }
        require(p.startDate().getYear() <= 9999 && p.startDate().getYear() >= 1970, "Invalid start date.");
        require(p.frequency() != WEEKLY || p.weekdays() != 0, "Select at least one weekday.");
        var date = !automatic && p.frequency() == WEEKLY ? p.weekly(p.startDate()) : p.startDate();
        // A February edit must not turn a monthly 31st into a permanent 28th.
        if (automatic || (previous != null && p.startDate().equals(s.dueDate)
                && p.frequency() == previous.frequency() && p.everyN() == previous.everyN()
                && p.weekdays() == previous.weekdays())) {
            s.plan = automatic
                    ? new Schedule.Plan(previous.name(), previous.action(), p.sourceId(), p.paymentId(), null,
                        previous.loanId(), previous.amount(), null, previous.startDate(), previous.endDate(),
                        p.localTime(), previous.timeZone(), previous.frequency(), previous.everyN(), previous.weekdays())
                    : new Schedule.Plan(p.name(), p.action(), p.sourceId(), p.paymentId(), p.categoryId(), p.loanId(),
                        p.amount(), p.interest(), previous.startDate(), p.endDate(), p.localTime(), p.timeZone(),
                        p.frequency(), p.everyN(), p.weekdays());
        } else {
            s.plan = p;
        }
        s.queue(date);
        require(s.active && !s.nextRun.isBefore(Instant.now().minusSeconds(60)), "Choose an upcoming occurrence within the date range.");
        var source = sources.findByIdAndUserId(p.sourceId(), owner)
                .orElseThrow(() -> new ResponseStatusException(BAD_REQUEST, "Choose an account."));
        source.requireActive();
        if (p.paymentId() != null) {
            var method = methods.findByIdAndUserId(p.paymentId(), owner)
                    .orElseThrow(() -> new ResponseStatusException(BAD_REQUEST, "Choose a payment method."));
            require(source.getType() != SourceType.CASH || "Cash".equalsIgnoreCase(method.getName().trim()), "Use cash for a cash account.");
        } else require(source.getType() == SourceType.CASH, "Choose a payment method.");

        if (p.action() == INCOME || p.action() == EXPENSE) {
            require(p.amount() != null && p.loanId() == null && p.categoryId() != null &&
                    categories.findByIdAndUserId(p.categoryId(), owner)
                        .filter(c -> c.getType().name().equals(p.action().name())).isPresent(),
                    "Enter an amount and a matching category.");
        } else {
            require(p.loanId() != null && source.getType() != SourceType.CARD, "Choose a credit or debit and a bank or cash account.");
            Loan loan = linked(s);
            require(loan.getOutstanding().signum() > 0, "Already settled.");
            boolean duplicate = s.id == null
                    ? schedules.findByOwnerIdAndPlanLoanIdAndPlanActionAndActiveTrue(owner, p.loanId(), p.action()).isPresent()
                    : schedules.hasOtherActive(owner, p.loanId(), p.action(), s.id);
            require(!duplicate,
                    "An active schedule already exists for this payment.");
            var kind = loan.getKind();
            require((p.action() == REPAYMENT) == (kind == null), "Choose a matching payment type.");
            if (previous == null || !p.loanId().equals(previous.loanId()) || previous.action() != p.action()) {
                s.expectedStep = loan.getPayments().size();
            }
            if (p.action() == PAYOUT) {
                require(p.frequency() == ONCE, "Payouts are one-time payments.");
                require(kind.actualReceipt() ? p.amount() != null : !s.dueDate.isBefore(loan.getMaturityDate()),
                        "Enter the actual receipt or schedule on or after maturity.");
            } else if (p.action() == CONTRIBUTION) {
                require(kind != DebitKind.FD && s.expectedStep + 1 < loan.getContributionCount(), "No contributions remaining.");
                require(automatic || kind.fixedContribution() || p.amount() != null, "Enter a contribution.");
            } else require(!loan.getInstallments().isEmpty() || p.amount() != null, "Enter a repayment.");
        }
    }

    private Schedule lock(UUID owner, UUID id) {
        // Use the same lock order as manual payments.
        em.find(User.class, owner, LockModeType.PESSIMISTIC_WRITE);
        return schedules.findByIdAndOwnerId(id, owner).orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    }

    public void stop(UUID owner, UUID id) {
        changes.mark(owner);
        var s = lock(owner, id);
        require(s.active && s.failure == null, "Resolve the pending occurrence first.");
        events.save(new PostingEvent(s, "STOPPED", null));
        audit.record(owner, Area.SCHEDULES, "Stopped schedule", s.id, s.plan.name());
        s.active = false;
    }

    public void run(UUID owner, UUID id, UUID run, Instant now) {
        var s = lock(owner, id);
        if (s.active && s.failure == null && s.runId.equals(run) && !s.nextRun.isAfter(now)) {
            changes.mark(owner);
            if (Boolean.TRUE.equals(s.automatic) && s.plan.action() == CONTRIBUTION && s.plan.amount() == null) {
                s.failure = "Enter the actual Savings Scheme contribution amount.";
                events.save(new PostingEvent(s, "AWAITING_AMOUNT", null));
                audit.record(owner, Area.SCHEDULES, "Contribution amount required", s.id, s.plan.name());
                return;
            }
            post(s, s.plan.sourceId(), s.plan.paymentId(), "POSTED", null);
        }
    }

    public void fail(UUID owner, UUID id, UUID run, String message) {
        var s = lock(owner, id);
        if (!s.active || !s.runId.equals(run) || s.failure != null) return;
        changes.mark(owner);
        s.failure = message;
        events.save(new PostingEvent(s, "FAILED", null));
        audit.record(owner, Area.SCHEDULES, "Scheduled transaction failed", s.id, s.plan.name());
    }

    public void resolve(UUID owner, UUID id, UUID run, boolean skip, UUID source, UUID payment, java.math.BigDecimal amount) {
        changes.mark(owner);
        var s = lock(owner, id);
        if (s.failure == null || !s.runId.equals(run)) throw new ResponseStatusException(CONFLICT, "Occurrence already handled.");
        if (skip) {
            finish(s, "SKIPPED", null, false);
        } else {
            require(source != null, "Choose an account.");
            boolean variable = Boolean.TRUE.equals(s.automatic) && s.plan.amount() == null;
            require(!variable || amount != null, "Enter the contribution amount.");
            post(s, source, payment, variable ? "POSTED" : "RETRIED", variable ? amount : null);
        }
    }

    private void finish(Schedule s, String outcome, UUID transactionId, boolean done) {
        events.save(new PostingEvent(s, outcome, transactionId));
        String action = switch (outcome) {
            case "SKIPPED" -> "Skipped scheduled occurrence";
            case "ALREADY_PAID" -> "Scheduled payment already covered";
            case "RETRIED" -> "Retried scheduled payment";
            default -> "Posted scheduled transaction";
        };
        audit.record(s.ownerId, Area.SCHEDULES, action, s.id, s.plan.name());
        s.queue(done ? null : s.plan.after(s.dueDate));
    }

    private void post(Schedule s, UUID source, UUID payment, String outcome, java.math.BigDecimal amount) {
        var p = s.plan;
        if (p.loanId() == null) {
            var request = new TransactionRequest(p.name(), p.amount(), source, payment, p.categoryId(), Currency.INR, null);
            var tx = transactions.createTransaction(s.ownerId, request, s.nextRun, CategoryType.valueOf(p.action().name()));
            finish(s, outcome, tx.id(), false);
            return;
        }
        var loan = linked(s);
        boolean payout = p.action() == PAYOUT;
        boolean contribution = p.action() == CONTRIBUTION;
        boolean settled = loan.getOutstanding().signum() == 0;
        boolean complete = contribution && loan.getPayments().size()+1 >= loan.getContributionCount();
        // A manual payment may already have covered this occurrence.
        if (settled || complete || (!payout && loan.getPayments().size() > s.expectedStep)) {
            s.expectedStep++;
            finish(s, "ALREADY_PAID", null, settled || complete);
            return;
        }
        var movement = new LoanRequest.Movement(s.runId, source, payment, s.dueDate, ZoneId.of(p.timeZone()), null, s.nextRun);
        boolean chit = loan.getKind() == DebitKind.CHIT;
        boolean actualPayout = payout && loan.getKind().actualReceipt();
        boolean flexible = !payout && !contribution && loan.getInstallments().isEmpty();
        var request = new LoanRequest.Repayment(movement,
                loan.getInstallments().isEmpty() ? null : s.expectedStep + 1,
                contribution ? s.expectedStep + 2 : null, payout, actualPayout ? p.amount() : null,
                flexible ? p.amount().min(loan.getOutstanding()) : contribution && chit ? (amount == null ? p.amount() : amount) : null,
                contribution || actualPayout ? null : p.interest());
        var paid = lending.pay(s.ownerId, loan.getId(), request);
        var tx = paid.getPayments().stream().filter(item -> s.runId.equals(item.getRequestId()))
                .findFirst().orElseThrow().getTransactionId();
        if (Boolean.TRUE.equals(s.automatic)) {
            events.save(new PostingEvent(s, outcome, tx));
            automatic.advance(s, paid);
            return;
        }
        s.expectedStep++;
        finish(s, outcome, tx, paid.getOutstanding().signum() == 0 ||
                (contribution && s.expectedStep + 1 >= paid.getContributionCount()));
    }
}
