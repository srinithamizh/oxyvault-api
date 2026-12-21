package in.srinithamizh.oxyvault.entity;

import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name = "expense_plans", indexes = @Index(name = "idx_plans_owner", columnList = "user_id"))
public class ExpensePlan {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    public UUID id;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    public User user;

    @Column(nullable = false, length = 100)
    public String name;
}
