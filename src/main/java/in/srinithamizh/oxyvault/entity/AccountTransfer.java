package in.srinithamizh.oxyvault.entity;

import jakarta.persistence.*;
import in.srinithamizh.oxyvault.crypto.EncryptedText;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name="account_transfers", uniqueConstraints=@UniqueConstraint(columnNames={"owner_id","request_id"}), indexes=@Index(columnList="owner_id,created_at"))
public class AccountTransfer {
    @Id @GeneratedValue public UUID id;
    @Column(nullable=false) public UUID ownerId;
    public UUID requestId;
    public UUID originId;
    public UUID destinationId;
    @Convert(converter = EncryptedText.TransferOrigin.class)
    @Column(columnDefinition = "text")
    public String origin;
    @Convert(converter = EncryptedText.TransferDestination.class)
    @Column(columnDefinition = "text")
    public String destination;
    @Column(precision=19, scale=2) public BigDecimal amount;
    public Instant createdAt;
}
