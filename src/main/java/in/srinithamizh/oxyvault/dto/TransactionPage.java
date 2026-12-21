package in.srinithamizh.oxyvault.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public record TransactionPage(List<TransactionResponse> content, Metadata page,
                              BigDecimal totalIncome, BigDecimal totalExpense,
                              Instant firstTransactionAt, Instant lastTransactionAt,
                              Map<String, DailyTotals> dailyTotals) {
    public record DailyTotals(BigDecimal income, BigDecimal expense) {}
    public record Metadata(int size, int number, long totalElements, int totalPages) {}
}
