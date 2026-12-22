package in.srinithamizh.oxyvault.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name="savings_goals", indexes=@Index(columnList="owner_id"))
public class SavingsGoal {
    @Id @GeneratedValue public UUID id;
    @Column(nullable=false) public UUID ownerId;
    @Column(nullable=false,length=100) public String name;
    @Column(nullable=false,precision=19,scale=2) public BigDecimal target;
    @Column(nullable=false,precision=19,scale=2) public BigDecimal saved = BigDecimal.ZERO;
    public LocalDate deadline;
    @Version public long version;
    public boolean archived;
}
