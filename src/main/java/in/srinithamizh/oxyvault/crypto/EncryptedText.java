package in.srinithamizh.oxyvault.crypto;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

public abstract class EncryptedText implements AttributeConverter<String, String> {
    private final FieldCipher cipher;
    private final String column;

    protected EncryptedText(FieldCipher cipher, String column) {
        this.cipher = cipher;
        this.column = column;
    }

    @Override public String convertToDatabaseColumn(String value) { return cipher.encrypt(column, value); }
    @Override public String convertToEntityAttribute(String value) { return cipher.decrypt(column, value); }

    @Converter
    public static class UserFirstName extends EncryptedText {
        public UserFirstName(FieldCipher cipher) { super(cipher, "users.first_name"); }
    }

    @Converter
    public static class UserLastName extends EncryptedText {
        public UserLastName(FieldCipher cipher) { super(cipher, "users.last_name"); }
    }

    @Converter
    public static class UserEmail extends EncryptedText {
        public UserEmail(FieldCipher cipher) { super(cipher, "users.email"); }
    }

    @Converter
    public static class SourceLastFour extends EncryptedText {
        public SourceLastFour(FieldCipher cipher) { super(cipher, "sources.last_four"); }
    }

    @Converter
    public static class SourceProvider extends EncryptedText {
        public SourceProvider(FieldCipher cipher) { super(cipher, "sources.provider"); }
    }

    @Converter
    public static class LoanProvider extends EncryptedText {
        public LoanProvider(FieldCipher cipher) { super(cipher, "loans.provider"); }
    }

    @Converter
    public static class TransactionDescription extends EncryptedText {
        public TransactionDescription(FieldCipher cipher) { super(cipher, "transactions.description"); }
    }

    @Converter
    public static class TransactionAdditionalInfo extends EncryptedText {
        public TransactionAdditionalInfo(FieldCipher cipher) { super(cipher, "transactions.additional_description"); }
    }

    @Converter
    public static class TransactionFavoriteDescription extends EncryptedText {
        public TransactionFavoriteDescription(FieldCipher cipher) { super(cipher, "transaction_favorites.description"); }
    }

    @Converter
    public static class AuditEntryDetail extends EncryptedText {
        public AuditEntryDetail(FieldCipher cipher) { super(cipher, "audit_entries.detail"); }
    }

}
