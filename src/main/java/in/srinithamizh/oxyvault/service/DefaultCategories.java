package in.srinithamizh.oxyvault.service;

import in.srinithamizh.oxyvault.enums.CategoryType;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class DefaultCategories implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    private final FinanceChanges changes;

    private static final Map<CategoryType, List<String>> DEFAULTS = Map.of(
            CategoryType.INCOME, List.of(
                    "Salary", "Freelancing", "Business Income", "Rental Income", "Interest",
                    "Dividends", "Bonus", "Cashback & Rewards", "Gifts Received", "Other Income"),
            CategoryType.EXPENSE, List.of(
                    "Groceries", "Food & Dining", "Rent", "Electricity", "Water & Gas", "Mobile & Internet",
                    "Fuel", "Transportation", "Shopping", "Entertainment", "Healthcare", "Insurance",
                    "Education", "Travel & Vacation", "Personal Care", "Home Maintenance", "Vehicle Maintenance",
                    "Subscriptions", "Family Support", "Gifts & Donations", "Taxes", "Bank Charges",
                    "Pet Care", "Miscellaneous"));

    private record Key(String type, String name) {
        Key {
            name = name.strip().toLowerCase(Locale.ROOT);
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void createForNewUser(UUID owner) {
        insertMissing(owner, Set.of());
    }

    // Lock before checking existing names so concurrent startups and user edits serialize.
    // Never infer initialization from the presence of a category that the user can remove.
    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        var owners = jdbc.queryForList("""
                select id from users where categories_initialized = false order by id for update
                """, UUID.class);
        for (UUID owner : owners) {
            var existing = jdbc.query("select type, name from categories where user_id = ?",
                    (rs, row) -> new Key(rs.getString(1), rs.getString(2)), owner);
            if (insertMissing(owner, Set.copyOf(existing))) changes.mark(owner);
            jdbc.update("update users set categories_initialized = true where id = ?", owner);
        }
    }

    private boolean insertMissing(UUID owner, Set<Key> existing) {
        var rows = DEFAULTS.entrySet().stream()
                .flatMap(group -> group.getValue().stream()
                        .filter(name -> !existing.contains(new Key(group.getKey().name(), name)))
                        .map(name -> new Object[]{UUID.randomUUID(), owner, group.getKey().name(), name}))
                .toList();
        if (rows.isEmpty()) return false;
        jdbc.batchUpdate("insert into categories (id, user_id, type, name) values (?, ?, ?, ?)", rows);
        return true;
    }
}
