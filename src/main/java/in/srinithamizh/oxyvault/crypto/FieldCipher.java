package in.srinithamizh.oxyvault.crypto;

import org.springframework.beans.factory.annotation.Value;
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

    public FieldCipher(@Value("${DATA_ENCRYPTION_KEY}") String key) {
        byte[] master = Base64.getDecoder().decode(key);
        if (master.length != 32) throw new IllegalArgumentException("DATA_ENCRYPTION_KEY must encode 32 random bytes");
        var root = new SecretKeySpec(master, "HmacSHA256");
        encryptionKey = new SecretKeySpec(mac(root, "oxyvault:v1:encryption"), "AES");
        lookupKey = new SecretKeySpec(mac(root, "oxyvault:v1:email"), "HmacSHA256");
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
        return Base64.getEncoder().encodeToString(mac(lookupKey, email.trim().toLowerCase(Locale.ROOT)));
    }

    String encrypt(String field, String value) {
        if (value == null) return null;
        byte[] nonce = new byte[12];
        random.nextBytes(nonce);
        byte[] data = crypt(Cipher.ENCRYPT_MODE, field, nonce, value.getBytes(UTF_8));
        return PREFIX + Base64.getEncoder().encodeToString(
                ByteBuffer.allocate(nonce.length + data.length).put(nonce).put(data).array());
    }

    String decrypt(String field, String value) {
        if (value == null) return null;
        if (!value.startsWith(PREFIX)) throw new IllegalStateException("Expected encrypted " + field);
        var input = ByteBuffer.wrap(Base64.getDecoder().decode(value.substring(PREFIX.length())));
        if (input.remaining() < 28) throw new IllegalStateException("Truncated encrypted " + field);
        byte[] nonce = new byte[12];
        input.get(nonce);
        byte[] data = new byte[input.remaining()];
        input.get(data);
        return new String(crypt(Cipher.DECRYPT_MODE, field, nonce, data), UTF_8);
    }

    private byte[] crypt(int mode, String field, byte[] nonce, byte[] data) {
        try {
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, encryptionKey, new GCMParameterSpec(128, nonce));
            cipher.updateAAD((PREFIX + field).getBytes(UTF_8));
            return cipher.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot process encrypted " + field, e);
        }
    }
}
