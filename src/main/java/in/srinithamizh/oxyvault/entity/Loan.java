package in.srinithamizh.oxyvault.entity;

import in.srinithamizh.oxyvault.crypto.EncryptedText;
import com.fasterxml.jackson.annotation.JsonIgnore;
import in.srinithamizh.oxyvault.enums.LoanDirection;
import in.srinithamizh.oxyvault.enums.DebitKind;
import in.srinithamizh.oxyvault.enums.ContributionFrequency;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "loans", indexes = @Index(columnList = "user_id"))
@Getter @Setter
public class Loan {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @JsonIgnore @Column(nullable = false, name = "user_id")
    private UUID userId;
    @JsonIgnore @Column(unique = true)
    private UUID requestId;
    @Column(unique = true)
    private UUID legacySourceId;
    @Enumerated(EnumType.STRING) @Column(nullable = false)
    private LoanDirection direction;
    private String name;
    @Convert(converter = EncryptedText.LoanProvider.class)
    @Column(name = "provider", columnDefinition = "text")
    private String provider;
    @Column(precision = 19, scale = 2)
    private BigDecimal principal;
    @Column(precision = 19, scale = 2)
    private BigDecimal outstanding;
    @Column(precision = 7, scale = 4)
    private BigDecimal annualRate;
    @Column(precision = 19, scale = 2)
    private BigDecimal emi;
    private LocalDate startDate;
    private LocalDate settledOn;
    private UUID openingTransactionId;
    @JsonIgnore private java.time.Instant deletedAt;
    @Enumerated(EnumType.STRING)
    private DebitKind kind;
    @Enumerated(EnumType.STRING)
    private ContributionFrequency frequency;
    private Integer contributionCount;
    private LocalDate maturityDate;
    @Column(precision = 19, scale = 2)
    private BigDecimal expectedInterest;
    @Column(precision = 19, scale = 2)
    private BigDecimal firstContribution;

    @org.hibernate.annotations.BatchSize(size = 32)
    @OneToMany(cascade = CascadeType.ALL)
    @JoinColumn(name = "loan_id", nullable = false)
    @OrderBy("sequenceNumber")
    private List<LoanInstallment> installments = new ArrayList<>();

    @org.hibernate.annotations.BatchSize(size = 32)
    @OneToMany(cascade = CascadeType.ALL)
    @JoinColumn(name = "loan_id", nullable = false)
    @OrderBy("paidOn")
    private List<LoanPayment> payments = new ArrayList<>();

    public void loadHistory() {
        installments.size();
        payments.size();
    }
}
