package in.srinithamizh.oxyvault.entity;

import jakarta.persistence.*;

@Entity
@Table(name = "transaction_imports")
public class ImportReceipt {
    @Id
    @Column(length = 101)
    private String fingerprint;

    protected ImportReceipt() {}

    public ImportReceipt(String fingerprint) {
        this.fingerprint = fingerprint;
    }
}
