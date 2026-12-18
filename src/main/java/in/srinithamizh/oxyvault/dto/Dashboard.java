package in.srinithamizh.oxyvault.dto;

import in.srinithamizh.oxyvault.enums.CategoryType;
import in.srinithamizh.oxyvault.enums.DebitKind;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record Dashboard(List<Day> days, List<CategoryTotal> categories, List<Entry> recent) {
    public record Day(LocalDate date, BigDecimal income, BigDecimal expense) {}
    public record CategoryTotal(UUID id, String name, BigDecimal amount) {}
    public record Entry(UUID id, Instant createdAt, String description, BigDecimal amount,
                        UUID categoryId, String category, CategoryType type, String source, UUID loanId, BigDecimal loanInterest, DebitKind kind) {}
}
