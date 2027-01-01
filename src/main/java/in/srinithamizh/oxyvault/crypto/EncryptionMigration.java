package in.srinithamizh.oxyvault.crypto;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/** Run before Hibernate can change the legacy schema. PostgreSQL DDL and data commit together. */
@Component
final class EncryptionMigration implements HibernatePropertiesCustomizer {
    private static final Map<String, List<String>> COLUMNS = Map.of(
            "users", List.of("first_name", "last_name", "email"),
            "transactions", List.of("description", "additional_description"),
            "transaction_favorites", List.of("description"),
            "sources", List.of("provider", "last_four"),
            "loans", List.of("provider"),
            "audit_entries", List.of("detail"));
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final FieldCipher cipher;
    private final boolean migrate;

    EncryptionMigration(DataSource source, FieldCipher cipher,
                        @Value("${DATA_ENCRYPTION_MIGRATE:false}") boolean migrate) {
        this.source = source;
        this.jdbc = new JdbcTemplate(source);
        this.cipher = cipher;
        this.migrate = migrate;
    }

    @Override
    public void customize(Map<String, Object> properties) {
        new TransactionTemplate(new DataSourceTransactionManager(source)).executeWithoutResult(status -> {
            if (Boolean.TRUE.equals(jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Boolean>)
                    c -> "PostgreSQL".equals(c.getMetaData().getDatabaseProductName())))) {
                jdbc.execute("select pg_advisory_xact_lock(754329801)");
            }
            boolean vault = exists("vault_keys");
            if (vault || cipher.usesVault()) {
                if (!cipher.usesVault() || !vault || exists("field_encryption") || migrate) {
                    throw new IllegalStateException("Verify VAULT_COMPATIBILITY and database format. Do not backfill an encrypted vault.");
                }
                verifyVault();
                properties.put("hibernate.hbm2ddl.auto", "validate");
                properties.put("hibernate.physical_naming_strategy", new VaultNaming());
                return;
            }
            if (exists("field_encryption")) {
                String check = jdbc.queryForObject("select key_check from field_encryption where version = 1", String.class);
                if (!"verified".equals(cipher.decrypt("field_encryption.key_check", check))) {
                    throw new IllegalStateException("Incorrect DATA_ENCRYPTION_KEY");
                }
                return;
            }
            var tables = COLUMNS.keySet().stream().filter(this::exists).sorted().toList();
            if (!tables.isEmpty()) {
                if (!migrate) throw new IllegalStateException("Back up database and stop old writers before setting DATA_ENCRYPTION_MIGRATE=true");
                if (Boolean.TRUE.equals(jdbc.queryForObject("""
                        select exists(select 1 from information_schema.columns where table_schema = current_schema
                        and lower(table_name) = 'users' and lower(column_name) = 'email_lookup')
                        """, Boolean.class))) {
                    throw new IllegalStateException("Encryption metadata missing. Restore it before continuing.");
                }
                tables.forEach(this::backfill);
            }
            jdbc.execute("create table field_encryption (version integer primary key, key_check text not null)");
            jdbc.update("insert into field_encryption values (1, ?)", cipher.encrypt("field_encryption.key_check", "verified"));
        });
    }

    private void verifyVault() {
        var expected = cipher.emailLookup("vault-key-check");
        boolean active = false;
        for (var row : jdbc.queryForList("select version_id, proof from vault_keys")) {
            String version = (String) row.get("version_id");
            String proof = (String) row.get("proof");
            if (!proof.startsWith("ov1:" + version + ":")
                    || !expected.equals(cipher.decrypt("vault_keys." + version, proof))) {
                throw new IllegalStateException("Incorrect vault keys");
            }
            active |= version.equals(cipher.activeVersion());
        }
        if (!active) throw new IllegalStateException("Missing proof for active vault key");
    }

    private boolean exists(String table) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from information_schema.tables
                where table_schema = current_schema and lower(table_name) = ?)
                """, Boolean.class, table));
    }

    private void backfill(String table) {
        List<String> fields = COLUMNS.get(table);
        boolean users = table.equals("users");
        for (String field : fields) {
            jdbc.execute("alter table " + table + " alter column " + field + " type text");
        }
        if (users) jdbc.execute("alter table users add column email_lookup varchar(44)");
        String columns = String.join(", ", fields);
        String assignments = fields.stream().map(f -> f + " = ?").collect(Collectors.joining(", "));
        String update = "update " + table + " set " + assignments + (users ? ", email_lookup = ?" : "") + " where id = ?";
        UUID after = null;
        while (true) {
            String select = "select id, " + columns + " from " + table
                    + (after == null ? "" : " where id > ?") + " order by id limit 500";
            var rows = after == null ? jdbc.queryForList(select) : jdbc.queryForList(select, after);
            if (rows.isEmpty()) break;
            jdbc.batchUpdate(update, rows, rows.size(), (statement, row) -> {
                int index = 1;
                for (String field : fields) {
                    statement.setString(index++, cipher.encrypt(table + "." + field, (String) row.get(field)));
                }
                if (users) statement.setString(index++, cipher.emailLookup((String) row.get("email")));
                statement.setObject(index, row.get("id"));
            });
            after = (UUID) rows.getLast().get("id");
        }
        if (users) {
            jdbc.execute("alter table users alter column email_lookup set not null");
            jdbc.execute("alter table users add constraint users_email_lookup_unique unique (email_lookup)");
        }
    }
}
