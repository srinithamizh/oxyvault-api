package in.srinithamizh.oxyvault.schedule;

import java.util.stream.Collectors;
import java.util.function.Function;
import in.srinithamizh.oxyvault.enums.LoanDirection;
import in.srinithamizh.oxyvault.repository.LoanRepository;
import in.srinithamizh.oxyvault.security.UserPrincipal;
import in.srinithamizh.oxyvault.service.NetWorth;
import java.math.RoundingMode;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static java.math.BigDecimal.ZERO;
import static in.srinithamizh.oxyvault.schedule.Schedule.Action.*;

@RestController
@RequiredArgsConstructor
public class AvailabilityController {
    private final NetWorth wealth;
    private final JdbcTemplate jdbc;
    private final in.srinithamizh.oxyvault.crypto.EncryptedText.LoanName loanNames;
    private final ScheduleRepository schedules;
    private final LoanRepository loans;

    public record Available(LocalDate through, BigDecimal liquid, BigDecimal plans, BigDecimal installments,
                            BigDecimal scheduled, int unpriced, BigDecimal savings, BigDecimal available,
                            LocalDate today, int daysLeft, BigDecimal dailyLimit, NetWorth.Breakdown netWorth,
                            PaymentWindow.Forecast forecast, String financeRevision) {}

    @GetMapping("/net-worth")
    public NetWorth.Details details(@AuthenticationPrincipal UserPrincipal user) {
        return wealth.details(user.getId());
    }

    @GetMapping("/availability")
    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Available get(@AuthenticationPrincipal UserPrincipal user, @RequestParam(defaultValue="UTC") String timeZone) {
        LocalDate today;
        try { today = LocalDate.now(ZoneId.of(timeZone)); }
        catch (DateTimeException e) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid time zone."); }
        var end = today.withDayOfMonth(today.lengthOfMonth());
        int daysLeft = today.lengthOfMonth() - today.getDayOfMonth() + 1;
        var window = new PaymentWindow(today);
        var owner = user.getId();
        var snapshot = wealth.calculate(owner);
        var liquid = snapshot.liquid();
        var savings = snapshot.reserved();
        // Cover both the spending month and the seven-day forecast. Undated plans only affect available spending.
        var horizon = end.isAfter(today.plusDays(6)) ? end : today.plusDays(6);
        jdbc.query("""
                with pending as (
                    select i.id, i.title, i.due_date, coalesce(i.final_total,i.total)-coalesce(t.paid,0) as amount
                    from expense_plans p join plan_items i on i.plan_id=p.id
                    left join (
                        select x.plan_item_id,sum(case when c.type='EXPENSE' then x.amount else -x.amount end) as paid
                        from transactions x join categories c on c.id=x.category_id
                        where x.user_id=? and x.plan_item_id is not null group by x.plan_item_id
                    ) t on t.plan_item_id=i.id
                    where p.user_id=? and p.status='ACTIVE' and i.kind='EXPENSE'
                )
                select due_date,title,amount from pending where amount>0 and (due_date is null or due_date<=?)
                """, rs -> {
            window.add(rs.getObject(1,LocalDate.class), rs.getString(2), PaymentWindow.Kind.PLAN, rs.getBigDecimal(3));
        }, owner, owner, horizon);
        // Installments are authoritative even if automatic posting was stopped.
        jdbc.query("""
                select i.due_date,l.name,i.principal+i.interest as amount
                from loan_installments i join loans l on l.id=i.loan_id
                where l.user_id=? and l.deleted_at is null and l.direction='CREDIT' and l.outstanding>0
                and i.paid_on is null and i.due_date<=?
                """, rs -> {
            window.add(rs.getObject(1,LocalDate.class), loanNames.convertToEntityAttribute(rs.getString(2)), PaymentWindow.Kind.EMI, rs.getBigDecimal(3));
        }, owner, horizon);
        var due = schedules.dueForSpending(owner, Set.of(EXPENSE, REPAYMENT, CONTRIBUTION));
        var ids = due.stream().map(s -> s.plan.loanId()).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<UUID, LoanRepository.Commitment> linked = ids.isEmpty() ? Map.of() :
                loans.commitments(owner, ids).stream().collect(Collectors.toMap(LoanRepository.Commitment::getId, Function.identity()));
        for (var s : due) {
            var p = s.plan;
            var loan = p.loanId() == null ? null : linked.get(p.loanId());
            if (p.loanId() != null && loan == null) continue;
            if (p.action()==REPAYMENT && (loan==null || loan.getDirection()!=LoanDirection.CREDIT
                    || loan.getInstallmentCount() > 0)) continue;
            // LoanService posts fixed investments at the contract amount even for custom schedules.
            var amount = p.action() == CONTRIBUTION && loan != null && loan.getKind().fixedContribution()
                    ? loan.getFirstContribution() : p.amount();
            var kind = switch (p.action()) {
                case CONTRIBUTION -> PaymentWindow.Kind.INVESTMENT;
                case REPAYMENT -> PaymentWindow.Kind.REPAYMENT;
                default -> PaymentWindow.Kind.EXPENSE;
            };
            int step = s.expectedStep;
            var outstanding = loan==null ? ZERO : loan.getOutstanding();
            for (var day=s.dueDate; day!=null && window.needed(day) && (p.endDate()==null || !day.isAfter(p.endDate()));
                 day=p.after(day), step++) {
                if (loan!=null && step<loan.getPaymentCount()) continue;
                if (p.action()==CONTRIBUTION && loan!=null && step+1>=loan.getContributionCount()) break;
                if (p.action()==REPAYMENT) {
                    var principal = p.amount().min(outstanding);
                    window.add(day, p.name(), kind, principal.add(Objects.requireNonNullElse(p.interest(),ZERO)));
                    outstanding = outstanding.subtract(principal);
                    if (outstanding.signum()==0) break;
                } else {
                    String name = p.action() == CONTRIBUTION && loan != null && Boolean.TRUE.equals(s.automatic)
                            ? loan.getName() + " · Contribution " + (step + 2) : p.name();
                    window.add(day, name, kind, amount);
                }
            }
        }
        var available = liquid.subtract(savings).subtract(window.plans).subtract(window.installments).subtract(window.scheduled);
        var limit = available.max(ZERO).divide(BigDecimal.valueOf(daysLeft), 2, RoundingMode.DOWN);
        return new Available(end, liquid, window.plans, window.installments, window.scheduled, window.unpriced,
                savings, available, today, daysLeft, limit, snapshot.netWorth(), window.forecast(), snapshot.financeRevision());
    }
}
