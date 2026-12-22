package in.srinithamizh.oxyvault.service;

import in.srinithamizh.oxyvault.audit.AuditEntry.Area;
import in.srinithamizh.oxyvault.audit.AuditLog;
import in.srinithamizh.oxyvault.entity.*;
import in.srinithamizh.oxyvault.enums.CategoryType;
import in.srinithamizh.oxyvault.security.UserPrincipal;
import jakarta.persistence.EntityManager;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import in.srinithamizh.oxyvault.repository.*;
import in.srinithamizh.oxyvault.enums.SourceType;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static java.math.BigDecimal.ZERO;

@RestController
@RequiredArgsConstructor
@Transactional
public class MoneyController {
    private final EntityManager em;
    private final FinanceChanges changes;
    private final SourceRepository sources;
    private final CategoryRepository categories;
    private final AuditLog audit;

    public record Transfer(@NotNull UUID requestId, @NotNull UUID originId, @NotNull UUID destinationId,
                           @NotNull @Positive @Digits(integer=17,fraction=2) BigDecimal amount) {}

    @GetMapping("/transfers")
    @Transactional(readOnly = true)
    public List<AccountTransfer> recent(@AuthenticationPrincipal UserPrincipal user) {
        return em.createQuery("from AccountTransfer where ownerId=:owner order by createdAt desc", AccountTransfer.class)
                .setParameter("owner",user.getId()).setMaxResults(100).getResultList();
    }

    @PostMapping("/transfers")
    public AccountTransfer transfer(@AuthenticationPrincipal UserPrincipal user, @Valid @RequestBody Transfer input) {
        UUID owner = user.getId();
        changes.mark(owner);
        var prior = em.createQuery("from AccountTransfer where ownerId=:owner and requestId=:key",AccountTransfer.class)
                .setParameter("owner",owner).setParameter("key",input.requestId()).getResultList();
        if (!prior.isEmpty()) {
            var saved = prior.getFirst();
            if (saved.originId.equals(input.originId()) && saved.destinationId.equals(input.destinationId())
                    && saved.amount.compareTo(input.amount()) == 0) return saved;
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Transfer already recorded with different details.");
        }
        if (input.originId().equals(input.destinationId())) throw invalid("Choose two different accounts.");
        var from = sources.findByIdAndUserIdForUpdate(input.originId(),owner).orElseThrow(() -> invalid("Invalid origin."));
        var to = sources.findByIdAndUserIdForUpdate(input.destinationId(),owner).orElseThrow(() -> invalid("Invalid destination."));
        from.requireActive();
        to.requireActive();
        if (from.getType()==SourceType.CARD) throw invalid("Choose a bank or cash account.");
        var debit = from.getBalance().subtract(input.amount());
        var credit = to.getBalance().add(to.getType()==SourceType.CARD ? input.amount().negate() : input.amount());
        if (debit.signum()<0 || credit.signum()<0 || credit.precision()-credit.scale()>17)
            throw invalid("Check the available balance and destination limit.");
        from.setBalance(debit);
        to.setBalance(credit);
        var row = new AccountTransfer();
        row.ownerId = owner;
        row.requestId = input.requestId();
        row.originId = from.getId();
        row.destinationId = to.getId();
        row.origin = from.getName();
        row.destination = to.getName();
        row.amount = input.amount();
        row.createdAt = Instant.now();
        em.persist(row);
        audit.record(owner,Area.FINANCE,"Transferred funds",row.id,row.origin+" → "+row.destination+" · "+row.amount);
        return row;
    }

    public record Limit(@NotNull YearMonth month, UUID categoryId,
                        @NotNull @PositiveOrZero @Digits(integer=17,fraction=2) BigDecimal amount, boolean rollover) {}

    private LocalDate start(YearMonth month) {
        if (month.getYear()<1900 || month.getYear()>9999) throw invalid("Invalid month.");
        return month.atDay(1);
    }

    @PutMapping("/budgets")
    public void set(@AuthenticationPrincipal UserPrincipal user, @Valid @RequestBody Limit input) {
        var owner = user.getId();
        changes.mark(owner);
        String scope = input.categoryId()==null ? "all" : input.categoryId().toString();
        if (input.categoryId()!=null) categories.findByIdAndUserId(input.categoryId(),owner)
                .filter(c -> c.getType()==CategoryType.EXPENSE).orElseThrow(() -> invalid("Choose an expense category."));
        var date = start(input.month());
        var row = em.createQuery("from MonthlyBudget where ownerId=:owner and scope=:scope and starts=:date",MonthlyBudget.class)
                .setParameter("owner",owner).setParameter("scope",scope).setParameter("date",date)
                .getResultStream().findFirst().orElseGet(MonthlyBudget::new);
        row.ownerId = owner;
        row.starts = date;
        row.scope = scope;
        row.amount = input.amount();
        row.rollover = input.rollover();
        em.persist(row);
        audit.record(owner,Area.FINANCE,"Updated monthly budget",row.id,input.month()+" · "+scope+" · "+row.amount);
    }

    public record Progress(String scope, String name, BigDecimal amount, boolean rollover, BigDecimal carried,
                           BigDecimal spent, BigDecimal previous) {}

    @GetMapping("/budgets")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Progress> budgets(@AuthenticationPrincipal UserPrincipal user, @RequestParam YearMonth month,
                                  @RequestParam(defaultValue="UTC") String timeZone) {
        ZoneId zone;
        try { zone = ZoneId.of(timeZone); }
        catch (DateTimeException e) { throw invalid("Invalid time zone."); }
        var date = start(month);
        var owner = user.getId();
        var current = new HashMap<String,MonthlyBudget>();
        var previous = new HashMap<String,MonthlyBudget>();
        // A scope needs only this month's change and its most recent prior limit.
        for (var row : em.createQuery("""
                from MonthlyBudget b where b.ownerId=:owner and (b.starts=:date or
                    b.starts=(select max(prev.starts) from MonthlyBudget prev
                              where prev.ownerId=b.ownerId and prev.scope=b.scope and prev.starts<:date))
                order by b.starts
                """,MonthlyBudget.class)
                .setParameter("owner",owner).setParameter("date",date).getResultList()) {
            current.put(row.scope,row);
            if (row.starts.isBefore(date)) previous.put(row.scope,row);
        }
        if (current.values().stream().noneMatch(limit -> limit.amount.signum() > 0)) return List.of();
        var now = new HashMap<String,BigDecimal>();
        var before = new HashMap<String,BigDecimal>();
        em.createQuery("""
                select t.category.id,
                       sum(case when t.createdAt >= :boundary then t.amount else 0 end),
                       sum(case when t.createdAt < :boundary then t.amount else 0 end)
                from Transaction t where t.user.id=:owner and t.category.type=:kind
                and t.createdAt>=:start and t.createdAt<:end
                group by t.category.id
                """,Object[].class).setParameter("owner",owner).setParameter("kind",CategoryType.EXPENSE)
                .setParameter("start",date.minusMonths(1).atStartOfDay(zone).toInstant())
                .setParameter("boundary",date.atStartOfDay(zone).toInstant())
                .setParameter("end",date.plusMonths(1).atStartOfDay(zone).toInstant()).getResultList()
                .forEach(row -> {
                    addSpending(now, row[0].toString(), (BigDecimal)row[1]);
                    addSpending(before, row[0].toString(), (BigDecimal)row[2]);
                });
        var names = new LinkedHashMap<String,String>();
        names.put("all","Overall");
        categories.findAllByUserIdAndTypeOrderByNameAsc(owner,CategoryType.EXPENSE)
                .forEach(c -> names.put(c.getId().toString(),c.getName()));
        var result = new ArrayList<Progress>();
        names.forEach((scope,name) -> {
            var limit = current.get(scope);
            if (limit==null || limit.amount.signum()==0) return;
            var last = before.getOrDefault(scope,ZERO);
            var carry = limit.rollover && previous.containsKey(scope)
                    ? previous.get(scope).amount.subtract(last).max(ZERO) : ZERO;
            result.add(new Progress(scope,name,limit.amount,limit.rollover,carry,now.getOrDefault(scope,ZERO),last));
        });
        return result;
    }

    private static void addSpending(Map<String, BigDecimal> totals, String category, BigDecimal amount) {
        totals.put(category, amount);
        totals.merge("all", amount, BigDecimal::add);
    }

    private ResponseStatusException invalid(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST,reason);
    }
}
