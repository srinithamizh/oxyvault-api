package in.srinithamizh.oxyvault.service;

import in.srinithamizh.oxyvault.dto.Dashboard;
import in.srinithamizh.oxyvault.dto.Dashboard.CategoryTotal;
import in.srinithamizh.oxyvault.dto.Dashboard.Day;
import in.srinithamizh.oxyvault.enums.CategoryType;
import in.srinithamizh.oxyvault.enums.DebitKind;
import in.srinithamizh.oxyvault.repository.TransactionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.HashMap;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class DashboardService {
    private final TransactionRepository transactions;
    private final JdbcTemplate jdbc;
    private final in.srinithamizh.oxyvault.crypto.EncryptedText.LoanName loanNames;
    private final BudgetProgress budgets;
    private final in.srinithamizh.oxyvault.repository.SourceRepository sources;

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Dashboard currentMonth(UUID userId, ZoneId zone) {
        LocalDate today = LocalDate.now(zone);
        LocalDate start = today.withDayOfMonth(1);
        LocalDate previousThrough = today.minusMonths(1);
        var previous = transactions.previousTotals(userId, start.minusMonths(1).atStartOfDay(zone).toInstant(),
                previousThrough.plusDays(1).atStartOfDay(zone).toInstant());
        var entries = transactions.dashboardEntries(userId, start.atStartOfDay(zone).toInstant(),
                today.plusDays(1).atStartOfDay(zone).toInstant());
        var income = new HashMap<LocalDate, BigDecimal>();
        var expense = new HashMap<LocalDate, BigDecimal>();
        var categories = new HashMap<UUID, CategoryTotal>();
        for (var entry : entries) {
            LocalDate date = entry.createdAt().atZone(zone).toLocalDate();
            // Savings payouts are cash receipts. Keep the signed return separate for Reports.
            boolean savingsPayout = entry.type() == CategoryType.INCOME &&
                    entry.kind() != null && entry.kind() != DebitKind.DEBIT;
            BigDecimal amount = entry.loanId() == null || savingsPayout ? entry.amount() : entry.loanInterest();
            if (amount.signum() == 0) continue;
            if (entry.type() == CategoryType.INCOME) {
                income.merge(date, amount, BigDecimal::add);
            } else {
                expense.merge(date, amount, BigDecimal::add);
                categories.merge(entry.categoryId(), new CategoryTotal(entry.categoryId(), entry.loanId() == null ? entry.category() : "Interest paid", amount),
                        (a, b) -> new CategoryTotal(a.id(), a.name(), a.amount().add(b.amount())));
            }
        }
        var days = start.datesUntil(today.plusDays(1)).map(date -> new Day(date,
                income.getOrDefault(date, BigDecimal.ZERO), expense.getOrDefault(date, BigDecimal.ZERO))).toList();
        log.debug("Dashboard days={} transactions={} expenseCategories={}", days.size(), entries.size(), categories.size());
        var received = income.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        var spent = expense.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        var saved = received.subtract(spent);
        var rate = received.signum() == 0 ? null : saved.movePointRight(2).divide(received, 1, RoundingMode.HALF_UP);
        record GoalSnapshot(String revision, Dashboard.Milestone goal) {}
        var snapshot = jdbc.queryForObject("""
                select u.finance_revision, g.name, g.saved, g.target from users u
                left join savings_goals g on g.owner_id=u.id and not g.archived and g.saved>0
                where u.id=? order by g.saved/g.target desc, g.deadline nulls last, g.id limit 1
                """, (rs, i) -> new GoalSnapshot(rs.getString(1), rs.getString(2) == null ? null :
                        new Dashboard.Milestone(rs.getString(2), rs.getBigDecimal(3).movePointRight(2)
                                .divide(rs.getBigDecimal(4),0,RoundingMode.DOWN).intValueExact())), userId);
        var accounts = sources.findByUserIdAndTypeNotAndSettledAtIsNull(userId,
                in.srinithamizh.oxyvault.enums.SourceType.LOAN).stream()
                .sorted(Comparator.comparing(Dashboard.Account::name)).toList();
        var alerts = budgets.forMonth(userId, start, zone).stream().map(row -> {
            var limit = row.amount().add(row.carried());
            var percent = row.spent().movePointRight(2).divide(limit, 0, RoundingMode.DOWN);
            return new Dashboard.BudgetAlert(row.name(), percent.min(BigDecimal.valueOf(Integer.MAX_VALUE)).intValue(),
                    limit.subtract(row.spent()));
        }).filter(alert -> alert.percent() >= 80).toList();
        var maturity = jdbc.query("""
                select name, maturity_date from loans
                where user_id=? and deleted_at is null and outstanding>0 and kind in ('FD','RD')
                and maturity_date between ? and ? order by maturity_date, id limit 1
                """, (rs, i) -> new Dashboard.Maturity(loanNames.convertToEntityAttribute(rs.getString(1)),rs.getObject(2,LocalDate.class)),
                userId,today,today.plusDays(30)).stream().findFirst().orElse(null);
        var summary = new Dashboard.Summary(received, spent, saved, rate, previousThrough,
                previous.getIncome(), previous.getExpense(), snapshot.goal(), maturity);
        return new Dashboard(days, categories.values().stream()
                .sorted(Comparator.comparing(CategoryTotal::amount).reversed().thenComparing(CategoryTotal::name))
                .toList(), entries.stream().limit(5).toList(), summary, accounts, alerts, snapshot.revision());
    }
}
