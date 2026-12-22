package in.srinithamizh.oxyvault.schedule;

import java.util.stream.Collectors;
import java.util.function.Function;
import in.srinithamizh.oxyvault.enums.LoanDirection;
import in.srinithamizh.oxyvault.repository.LoanRepository;
import in.srinithamizh.oxyvault.security.UserPrincipal;
import in.srinithamizh.oxyvault.service.SavingsBalances;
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
    private final SavingsBalances balances;
    private final JdbcTemplate jdbc;
    private final ScheduleRepository schedules;
    private final LoanRepository loans;

    public record Available(LocalDate through, BigDecimal liquid, BigDecimal plans, BigDecimal installments,
                            BigDecimal scheduled, int unpriced, BigDecimal savings, BigDecimal available) {}

    @GetMapping("/availability")
    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Available get(@AuthenticationPrincipal UserPrincipal user, @RequestParam(defaultValue="UTC") String timeZone) {
        LocalDate end;
        try { end = YearMonth.now(ZoneId.of(timeZone)).atEndOfMonth(); }
        catch (DateTimeException e) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid time zone."); }
        var owner = user.getId();
        var liquid = balances.liquid(owner);
        var savings = balances.reserved(owner);
        var plans = jdbc.queryForObject("""
                select coalesce(sum(greatest(coalesce(i.final_total,i.total)-coalesce(t.paid,0),0)),0)
                from expense_plans p join plan_items i on i.plan_id=p.id
                left join (
                    select x.plan_item_id,sum(case when c.type='EXPENSE' then x.amount else -x.amount end) as paid
                    from transactions x join categories c on c.id=x.category_id
                    where x.user_id=? group by x.plan_item_id
                ) t on t.plan_item_id=i.id
                where p.user_id=? and p.status='ACTIVE' and i.kind='EXPENSE'
                and (i.due_date is null or i.due_date<=?)
                """,BigDecimal.class,owner,owner,end);
        // The installment ledger remains authoritative even if its automatic posting was stopped.
        var installments = jdbc.queryForObject("""
                select coalesce(sum(i.principal+i.interest),0) from loan_installments i join loans l on l.id=i.loan_id
                where l.user_id=? and l.deleted_at is null and l.direction='CREDIT' and l.outstanding>0
                and i.paid_on is null and i.due_date<=?
                """,BigDecimal.class,owner,end);
        var scheduled = ZERO;
        int unpriced = 0;
        var due = schedules.dueForSpending(owner, end, Set.of(EXPENSE, REPAYMENT, CONTRIBUTION));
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
            int step = s.expectedStep;
            var outstanding = loan==null ? ZERO : loan.getOutstanding();
            for (var day=s.dueDate; day!=null && !day.isAfter(end) && (p.endDate()==null || !day.isAfter(p.endDate()));
                 day=p.after(day), step++) {
                if (loan!=null && step<loan.getPaymentCount()) continue;
                if (p.action()==CONTRIBUTION && loan!=null && step+1>=loan.getContributionCount()) break;
                if (amount==null) { unpriced++; continue; }
                if (p.action()==REPAYMENT) {
                    var principal = p.amount().min(outstanding);
                    scheduled = scheduled.add(principal).add(Objects.requireNonNullElse(p.interest(),ZERO));
                    outstanding = outstanding.subtract(principal);
                    if (outstanding.signum()==0) break;
                } else scheduled = scheduled.add(amount);
            }
        }
        return new Available(end,liquid,plans,installments,scheduled,unpriced,savings,
                liquid.subtract(savings).subtract(plans).subtract(installments).subtract(scheduled));
    }
}
