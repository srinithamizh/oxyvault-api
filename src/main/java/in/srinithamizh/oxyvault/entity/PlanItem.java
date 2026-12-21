package in.srinithamizh.oxyvault.entity;

import in.srinithamizh.oxyvault.enums.CategoryType;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "plan_items", indexes = @Index(name = "idx_items_plan", columnList = "plan_id"))
public class PlanItem {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    public UUID id;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "plan_id")
    public ExpensePlan plan;

    public boolean isPlanActive() {
        return plan.isActive();
    }

    @Column(nullable = false, length = 200)
    public String title;

    @Column(nullable = false, precision = 19, scale = 2)
    public BigDecimal total;

    @Column(precision = 19, scale = 2)
    public BigDecimal finalTotal;

    public BigDecimal effectiveTotal() {
        return finalTotal == null ? total : finalTotal;
    }

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    public CategoryType kind;

    public LocalDate dueDate;
}
