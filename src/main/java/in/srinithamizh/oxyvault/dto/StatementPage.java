package in.srinithamizh.oxyvault.dto;

import java.time.Instant;
import java.util.List;

public record StatementPage(String revision, boolean hasMore, List<Row> rows) {
    // Decimal strings preserve every paisa even for amounts beyond JavaScript's safe integer range.
    public record Row(Instant date, String type, String description, String amount,
                      String source, String category, String payment) {}
}
