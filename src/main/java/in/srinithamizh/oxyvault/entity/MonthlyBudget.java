package in.srinithamizh.oxyvault.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name="monthly_budgets", uniqueConstraints=@UniqueConstraint(columnNames={"owner_id","scope","starts"}))
public class MonthlyBudget {
    @Id @GeneratedValue public UUID id;
    @Column(nullable=false) public UUID ownerId;
    public String scope;
    public LocalDate starts;
    @Column(precision=19, scale=2) public BigDecimal amount;
    public boolean rollover;
}
