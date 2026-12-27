package in.srinithamizh.oxyvault.service;

import in.srinithamizh.oxyvault.entity.MonthlyBudget;
import in.srinithamizh.oxyvault.enums.CategoryType;
import in.srinithamizh.oxyvault.repository.CategoryRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import static java.math.BigDecimal.ZERO;

@Service
@RequiredArgsConstructor
public class BudgetProgress {
    private final EntityManager em;
    private final CategoryRepository categories;

    public record Progress(String scope, String name, BigDecimal amount, boolean rollover, BigDecimal carried,
                           BigDecimal spent, BigDecimal previous) {}

    public List<Progress> forMonth(UUID owner, LocalDate date, ZoneId zone) {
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

}
