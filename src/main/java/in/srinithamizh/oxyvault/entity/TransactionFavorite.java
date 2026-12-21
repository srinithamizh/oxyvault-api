package in.srinithamizh.oxyvault.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import in.srinithamizh.oxyvault.enums.CategoryType;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "transaction_favorites", indexes = @Index(name = "idx_favorite_owner", columnList = "owner_id"))
public class TransactionFavorite {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    public UUID id;
    @JsonIgnore @Column(nullable = false)
    public UUID ownerId;
    @Version
    public long version;
    @Column(nullable = false, length = 500)
    public String description;
    @Column(precision = 15, scale = 2)
    public BigDecimal amount;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 10)
    public CategoryType kind;

    // Keep templates editable if a source, method or category is later removed.
    @Column(nullable = false)
    public UUID sourceId;
    public UUID paymentId;
    @Column(nullable = false)
    public UUID categoryId;
}
