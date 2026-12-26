package in.srinithamizh.oxyvault.repository;

import in.srinithamizh.oxyvault.entity.Transaction;
import in.srinithamizh.oxyvault.dto.Dashboard;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface TransactionRepository
        extends JpaRepository<Transaction, UUID>, JpaSpecificationExecutor<Transaction> {

    interface PeriodTotals {
        java.math.BigDecimal getIncome();
        java.math.BigDecimal getExpense();
    }

    // Use the dashboard cash-flow convention without loading last month's individual entries.
    @Query("""
            select coalesce(sum(case when c.type = INCOME then
                        case when t.loanId is null or (l.kind is not null and l.kind <> DEBIT)
                             then t.amount else t.loanInterest end else 0 end), 0) as income,
                   coalesce(sum(case when c.type = EXPENSE then
                        case when t.loanId is null then t.amount else t.loanInterest end else 0 end), 0) as expense
            from Transaction t join t.category c left join Loan l on l.id=t.loanId and l.userId=t.user.id
            where t.user.id=:userId and t.createdAt>=:start and t.createdAt<:end
            """)
    PeriodTotals previousTotals(UUID userId, Instant start, Instant end);

    @Override
    @EntityGraph(attributePaths = "category")
    Page<Transaction> findAll(Specification<Transaction> specification, Pageable pageable);

    @Query("""
            select t.id, t.createdAt,
                   case when row_number() over (order by t.createdAt desc, t.id desc) <= 5 then t.description else null end,
                   t.amount, c.id, c.name, c.type, s.name, t.loanId, t.loanInterest, l.kind
            from Transaction t join t.category c join t.source s
            left join Loan l on l.id = t.loanId and l.userId = t.user.id
            where t.user.id = :userId and t.createdAt >= :start and t.createdAt < :end
            order by t.createdAt desc, t.id desc
            """)
    List<Dashboard.Entry> dashboardEntries(UUID userId, Instant start, Instant end);

    Optional<Transaction> findByIdAndUserId(UUID id, UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Transaction t where t.id = :id and t.user.id = :userId")
    Optional<Transaction> findByIdAndUserIdForUpdate(@Param("id") UUID id, @Param("userId") UUID userId);

    boolean existsBySourceId(UUID sourceId);

    boolean existsByPaymentId(UUID paymentId);

    boolean existsByCategoryId(UUID categoryId);
}
