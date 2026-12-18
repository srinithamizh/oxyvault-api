package in.srinithamizh.oxyvault.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record TransactionPage(List<TransactionResponse> content, Metadata page,
                              BigDecimal totalIncome, BigDecimal totalExpense,
                              Instant firstTransactionAt, Instant lastTransactionAt) {
    public record Metadata(int size, int number, long totalElements, int totalPages) {}
}
