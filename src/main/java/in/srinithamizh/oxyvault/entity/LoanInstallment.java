package in.srinithamizh.oxyvault.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "loan_installments", indexes = @Index(name = "idx_loan_installments_loan", columnList = "loan_id"))
@Getter @Setter
public class LoanInstallment {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private int sequenceNumber;
    private LocalDate dueDate;
    @Column(precision = 19, scale = 2)
    private BigDecimal principal;
    @Column(precision = 19, scale = 2)
    private BigDecimal interest;
    private LocalDate paidOn;
}
