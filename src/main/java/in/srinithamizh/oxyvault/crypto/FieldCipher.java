package in.srinithamizh.oxyvault.crypto;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import java.util.HexFormat;
import java.util.Map;
import java.util.HashMap;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;

import static java.nio.charset.StandardCharsets.UTF_8;

@Component
public final class FieldCipher {
    private static final String PREFIX = "ov1:";
    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec encryptionKey;
    private final SecretKeySpec lookupKey;

    // The original vault used separate lookup and versioned encryption keys.
    private final Map<String, SecretKeySpec> versions = new HashMap<>();
    private final String active;

    FieldCipher(String key) {
        this(key, false, "", "", "");
    }

    @Autowired
    public FieldCipher(@Value("${DATA_ENCRYPTION_KEY:}") String key,
                       @Value("${VAULT_COMPATIBILITY:false}") boolean vault,
                       @Value("${vault.active:}") String active,
                       @Value("${vault.keys:}") String keys,
                       @Value("${vault.lookup:}") String lookup) {
        this.active = vault ? active : null;
        if (vault) {
            for (String entry : keys.split(",")) {
                String[] parts = entry.split(":", 2);
                if (parts.length != 2 || !parts[0].matches("[a-zA-Z0-9_-]{1,32}")
                        || versions.putIfAbsent(parts[0], vaultKey(parts[1], "AES")) != null) {
                    throw new IllegalArgumentException("Invalid vault key configuration");
                }
            }
            encryptionKey = versions.get(active);
            if (encryptionKey == null) throw new IllegalArgumentException("Missing active vault key");
            lookupKey = vaultKey(lookup, "HmacSHA256");
            return;
        }
        byte[] master = Base64.getDecoder().decode(key);
        if (master.length != 32) throw new IllegalArgumentException("DATA_ENCRYPTION_KEY must encode 32 random bytes");
        var root = new SecretKeySpec(master, "HmacSHA256");
        encryptionKey = new SecretKeySpec(mac(root, "oxyvault:v1:encryption"), "AES");
        lookupKey = new SecretKeySpec(mac(root, "oxyvault:v1:email"), "HmacSHA256");
    }

    boolean usesVault() { return active != null; }

    String activeVersion() { return active; }

    private static SecretKeySpec vaultKey(String encoded, String algorithm) {
        byte[] bytes = Base64.getDecoder().decode(encoded);
        if (bytes.length != 32) throw new IllegalArgumentException("Invalid vault key length");
        return new SecretKeySpec(bytes, algorithm);
    }

    private static byte[] mac(SecretKeySpec key, String value) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return mac.doFinal(value.getBytes(UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public String emailLookup(String email) {
        if (usesVault()) return HexFormat.of().formatHex(mac(lookupKey, email.strip().toLowerCase(Locale.ROOT)));
        return Base64.getEncoder().encodeToString(mac(lookupKey, email.trim().toLowerCase(Locale.ROOT)));
    }

    String encrypt(String field, String value) {
        if (value == null) return null;
        byte[] nonce = new byte[12];
        random.nextBytes(nonce);
        byte[] data = crypt(Cipher.ENCRYPT_MODE, active, field, nonce, value.getBytes(UTF_8));
        if (usesVault()) {
            var encoder = Base64.getEncoder();
            return PREFIX + active + ":" + encoder.encodeToString(nonce) + ":" + encoder.encodeToString(data);
        }
        return PREFIX + Base64.getEncoder().encodeToString(
                ByteBuffer.allocate(nonce.length + data.length).put(nonce).put(data).array());
    }

    String decrypt(String field, String value) {
        if (value == null) return null;
        if (!value.startsWith(PREFIX)) throw new IllegalStateException("Expected encrypted " + field);
        if (usesVault()) {
            String[] parts = value.split(":", 4);
            if (parts.length != 4 || !versions.containsKey(parts[1])) throw new IllegalStateException("Unknown vault version");
            byte[] nonce = Base64.getDecoder().decode(parts[2]);
            if (nonce.length != 12) throw new IllegalStateException("Invalid vault nonce");
            return new String(crypt(Cipher.DECRYPT_MODE, parts[1], field, nonce,
                    Base64.getDecoder().decode(parts[3])), UTF_8);
        }
        var input = ByteBuffer.wrap(Base64.getDecoder().decode(value.substring(PREFIX.length())));
        if (input.remaining() < 28) throw new IllegalStateException("Truncated encrypted " + field);
        byte[] nonce = new byte[12];
        input.get(nonce);
        byte[] data = new byte[input.remaining()];
        input.get(data);
        return new String(crypt(Cipher.DECRYPT_MODE, null, field, nonce, data), UTF_8);
    }

    private byte[] crypt(int mode, String version, String field, byte[] nonce, byte[] data) {
        try {
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, version == null ? encryptionKey : versions.get(version), new GCMParameterSpec(128, nonce));
            cipher.updateAAD((PREFIX + (version == null ? "" : version + ":") + field).getBytes(UTF_8));
            return cipher.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot process encrypted " + field, e);
        }
    }
}
