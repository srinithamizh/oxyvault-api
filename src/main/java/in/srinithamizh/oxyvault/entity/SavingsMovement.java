package in.srinithamizh.oxyvault.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name="savings_movements", indexes=@Index(columnList="goal_id,created_at"))
public class SavingsMovement {
    @Id @GeneratedValue public UUID id;
    @Column(nullable=false) public UUID goalId;
    @Column(nullable=false) public Instant createdAt;
    @Column(nullable=false,precision=19,scale=2) public BigDecimal amount;
}
