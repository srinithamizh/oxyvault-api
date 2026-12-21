package in.srinithamizh.oxyvault.dto;

import in.srinithamizh.oxyvault.enums.CategoryType;
import java.time.Instant;
import java.util.List;

public record StatementPage(String revision, boolean hasMore, List<Row> rows) {
    // Decimal strings preserve every paisa even for amounts beyond JavaScript's safe integer range.
    public record Row(Instant date, CategoryType type, String description, String amount,
                      String source, String category, String payment) {}
}
