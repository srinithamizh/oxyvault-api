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
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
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

    @Transactional(readOnly = true)
    public Dashboard currentMonth(UUID userId, ZoneId zone) {
        LocalDate today = LocalDate.now(zone);
        LocalDate start = today.withDayOfMonth(1);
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
        return new Dashboard(days, categories.values().stream()
                .sorted(Comparator.comparing(CategoryTotal::amount).reversed().thenComparing(CategoryTotal::name))
                .toList(), entries.stream().limit(5).toList());
    }
}
