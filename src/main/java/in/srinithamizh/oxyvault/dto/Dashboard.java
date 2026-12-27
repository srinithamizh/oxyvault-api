package in.srinithamizh.oxyvault.dto;

import in.srinithamizh.oxyvault.enums.CategoryType;
import in.srinithamizh.oxyvault.enums.AccountType;
import in.srinithamizh.oxyvault.enums.SourceType;
import in.srinithamizh.oxyvault.enums.DebitKind;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record Dashboard(List<Day> days, List<CategoryTotal> categories, List<Entry> recent, Summary summary,
                        List<Account> accounts, List<BudgetAlert> budgetAlerts, String financeRevision) {
    public record Account(UUID id, SourceType type, String name, AccountType accountType, String lastFour, BigDecimal balance) {}
    public record BudgetAlert(String name, int percent, BigDecimal remaining) {}
    public record Milestone(String name, int percent) {}
    public record Maturity(String name, LocalDate date) {}
    public record Summary(BigDecimal income, BigDecimal expense, BigDecimal saved, BigDecimal savingsRate,
                          LocalDate previousThrough, BigDecimal previousIncome, BigDecimal previousExpense,
                          Milestone goal, Maturity maturity) {}
    public record Day(LocalDate date, BigDecimal income, BigDecimal expense) {}
    public record CategoryTotal(UUID id, String name, BigDecimal amount) {}
    public record Entry(UUID id, Instant createdAt, String description, BigDecimal amount,
                        UUID categoryId, String category, CategoryType type, String source, UUID loanId, BigDecimal loanInterest, DebitKind kind) {}
}
