package in.srinithamizh.oxyvault.entity;

import in.srinithamizh.oxyvault.crypto.EncryptedText;
import in.srinithamizh.oxyvault.enums.Currency;
import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "transactions",
        indexes = {@Index(name = "idx_transactions_user_created_at", columnList = "user_id, created_at"),
                @Index(name = "idx_transactions_plan_item", columnList = "plan_item_id")}
)
@Getter
@Setter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
public class Transaction {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Convert(converter = EncryptedText.TransactionDescription.class)
    @Column(name = "description", nullable = false, columnDefinition = "text")
    private String description;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "source_id", nullable = false)
    private Source source;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payment_id", nullable = false)
    private PaymentMethod payment;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "category_id", nullable = false)
    private Category category;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 3)
    private Currency currency;

    @Convert(converter = EncryptedText.TransactionAdditionalInfo.class)
    @Column(name = "additional_description", columnDefinition = "text")
    private String additionalInfo;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "plan_item_id")
    private PlanItem planItem;

    private UUID loanId;

    @Column(precision = 19, scale = 2)
    private BigDecimal loanInterest;

    @PrePersist
    private void setCreatedAndUpdatedAt() {
        Instant now = Instant.now();
        if (createdAt == null) createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    private void setUpdatedAt() {
        updatedAt = Instant.now();
    }
}
