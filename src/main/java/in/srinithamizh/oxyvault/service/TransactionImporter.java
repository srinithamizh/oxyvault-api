package in.srinithamizh.oxyvault.service;

import in.srinithamizh.oxyvault.dto.TransactionRequest;
import in.srinithamizh.oxyvault.entity.ImportReceipt;
import in.srinithamizh.oxyvault.enums.CategoryType;
import in.srinithamizh.oxyvault.enums.Currency;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class TransactionImporter {
    private final FinanceChanges changes;
    private final TransactionService transactions;
    private final EntityManager entities;
    private final ObjectMapper mapper;
    private static final Pattern UNSAFE = Pattern.compile("[<>\\p{Cc}\\p{Cf}]|^[\\p{Z}\\s]*[=+@-]");

    public record Batch(List<Row> rows) {}
    public record Row(Instant date, CategoryType type, String description, String amount,
                      UUID sourceId, UUID paymentId, UUID categoryId) {}

    private Row validate(Row row, int number) {
        if (row == null || row.date == null || row.date.isBefore(Instant.parse("1900-01-01T00:00:00Z"))
                || row.date.isAfter(Instant.now()) || row.date.getNano() != 0 || row.type == null || row.sourceId == null
                || row.categoryId == null || row.description == null || row.description.isBlank()
                || row.description.length() > 500 || UNSAFE.matcher(row.description).find()
                || row.amount == null || !row.amount.matches("[0-9]{1,17}(\\.[0-9]{1,2})?")
                || new BigDecimal(row.amount).signum() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid transaction at row " + number);
        }
        return new Row(row.date, row.type, row.description.strip(),
                new BigDecimal(row.amount).setScale(2).toPlainString(), row.sourceId, row.paymentId, row.categoryId);
    }

    @Transactional
    public void save(UUID owner, Batch batch) {
        if (batch == null || batch.rows == null || batch.rows.isEmpty() || batch.rows.size() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Import 1 to 100 transactions.");
        }
        var rows = new ArrayList<Row>();
        for (Row row : batch.rows) rows.add(validate(row, rows.size() + 2));

        // The owner lock serializes concurrent retries. A rollback also removes the receipt.
        changes.mark(owner);
        String key = owner + ":" + fingerprint(rows);
        if (entities.find(ImportReceipt.class, key) != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This batch was already imported.");
        }
        entities.persist(new ImportReceipt(key));
        for (Row row : rows) {
            var request = new TransactionRequest(row.description, new BigDecimal(row.amount), row.sourceId,
                    row.paymentId, row.categoryId, Currency.INR, null);
            transactions.createForLockedOwner(owner, request, row.date, row.type);
        }
    }

    private String fingerprint(List<Row> rows) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(rows)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }
}
