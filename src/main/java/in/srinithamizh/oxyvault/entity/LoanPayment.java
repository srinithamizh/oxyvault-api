package in.srinithamizh.oxyvault.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import in.srinithamizh.oxyvault.crypto.EncryptedText;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "loan_payments", indexes = @Index(name = "idx_loan_payments_loan", columnList = "loan_id"))
@Getter @Setter
public class LoanPayment {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @JsonIgnore @Column(unique = true)
    private UUID requestId;
    @Column(unique = true, nullable = false)
    private UUID transactionId;
    private Integer installmentNumber;
    private Integer contributionNumber;
    private LocalDate paidOn;
    @Column(precision = 19, scale = 2)
    private BigDecimal principal;
    @Column(precision = 19, scale = 2)
    private BigDecimal interest;
    @Convert(converter = EncryptedText.LoanPaymentAccount.class)
    @Column(columnDefinition = "text")
    private String account;
    private String method;
}
