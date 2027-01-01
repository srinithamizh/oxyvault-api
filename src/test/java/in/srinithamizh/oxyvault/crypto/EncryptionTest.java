package in.srinithamizh.oxyvault.crypto;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class EncryptionTest {
    private final FieldCipher cipher = new FieldCipher(Base64.getEncoder().encodeToString(new byte[32]));

    @Test
    void authenticatesColumnAndContentAndUsesFreshNonces() {
        String value = "ov1: private 💳".repeat(100);
        String encrypted = cipher.encrypt("transactions.description", value);
        assertNotEquals(encrypted, cipher.encrypt("transactions.description", value));
        assertEquals(value, cipher.decrypt("transactions.description", encrypted));
        assertThrows(IllegalStateException.class, () -> cipher.decrypt("users.email", encrypted));
        String modified = encrypted.substring(0, 25) + (encrypted.charAt(25) == 'A' ? 'B' : 'A') + encrypted.substring(26);
        assertThrows(IllegalStateException.class, () -> cipher.decrypt("transactions.description", modified));
        assertThrows(IllegalStateException.class, () -> cipher.decrypt("users.email", "plaintext"));
        assertThrows(IllegalArgumentException.class, () -> new FieldCipher("AAAA"));
    }

    @Test
    void upgradesLegacyRowsOnceAndChecksKeyOnRestart() {
        var db = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        var jdbc = new JdbcTemplate(db);
        jdbc.execute("create table users(id uuid primary key, first_name varchar(50), last_name varchar(50), email varchar(254) unique)");
        jdbc.update("insert into users values (?, 'Ada', 'Example', 'Ada@example.org')", UUID.randomUUID());
        jdbc.execute("create table sources(id uuid primary key, provider varchar(100), last_four varchar(4))");
        jdbc.execute("insert into sources select random_uuid(), null, '0123' from system_range(1,501)");
        var restart = new EncryptionMigration(db, cipher, false);
        assertThrows(IllegalStateException.class, () -> restart.customize(null));
        new EncryptionMigration(db, cipher, true).customize(null);
        restart.customize(null);
        var row = jdbc.queryForMap("select * from users");
        assertEquals("Ada", cipher.decrypt("users.first_name", (String) row.get("first_name")));
        assertEquals("Ada@example.org", cipher.decrypt("users.email", (String) row.get("email")));
        assertEquals(cipher.emailLookup("ada@example.org"), row.get("email_lookup"));
        assertEquals(501, jdbc.queryForObject("select count(distinct last_four) from sources where provider is null", Integer.class));
        var other = new FieldCipher(Base64.getEncoder().encodeToString("a".repeat(32).getBytes()));
        assertThrows(IllegalStateException.class, () -> new EncryptionMigration(db, other, true).customize(null));
    }

    @Test
    void preservesExistingVaultFormatAndRejectsMismatchedSettings() {
        String key = Base64.getEncoder().encodeToString(new byte[32]);
        String lookup = Base64.getEncoder().encodeToString("z".repeat(32).getBytes());
        var vault = new FieldCipher("", true, "v1", "v1:" + key, lookup);
        var db = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        var jdbc = new JdbcTemplate(db);
        jdbc.execute("create table vault_keys(version_id varchar(32) primary key, proof text not null)");
        jdbc.update("insert into vault_keys values ('v1', ?)", vault.encrypt("vault_keys.v1", vault.emailLookup("vault-key-check")));
        var props = new java.util.HashMap<String, Object>();
        new EncryptionMigration(db, vault, false).customize(props);
        assertInstanceOf(VaultNaming.class, props.get("hibernate.physical_naming_strategy"));
        assertEquals("validate", props.get("hibernate.hbm2ddl.auto"));
        var name = new EncryptedText.LoanName(vault);
        String stored = name.convertToDatabaseColumn("Loan");
        assertTrue(stored.startsWith("ov1:v1:"));
        assertEquals("Loan", name.convertToEntityAttribute(stored));
        assertEquals("Loan", new EncryptedText.LoanName(cipher).convertToDatabaseColumn("Loan"));
        assertEquals(64, vault.emailLookup("alice@example.org").length());
        var wrong = new FieldCipher("", true, "v1", "v1:" + key, key);
        assertThrows(IllegalStateException.class, () -> new EncryptionMigration(db, wrong, false).customize(props));
        assertThrows(IllegalStateException.class, () -> new EncryptionMigration(db, vault, true).customize(props));
        assertThrows(IllegalStateException.class, () -> new EncryptionMigration(db, cipher, true).customize(props));
    }
}
