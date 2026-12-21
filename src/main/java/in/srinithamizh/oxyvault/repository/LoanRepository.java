package in.srinithamizh.oxyvault.repository;

import in.srinithamizh.oxyvault.entity.Loan;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import in.srinithamizh.oxyvault.enums.DebitKind;
import org.springframework.data.jpa.repository.Query;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LoanRepository extends JpaRepository<Loan, UUID> {
    interface InvestmentKind {
        UUID getId();
        DebitKind getKind();
    }

    @Query("select l.id as id, l.kind as kind from Loan l where l.userId = :owner and l.id in :ids and l.kind is not null")
    List<InvestmentKind> investmentKinds(UUID owner, List<UUID> ids);

    default Map<UUID, DebitKind> kindsFor(UUID owner, List<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        return investmentKinds(owner, ids).stream().collect(Collectors.toMap(InvestmentKind::getId, InvestmentKind::getKind));
    }

    List<Loan> findByUserIdAndDeletedAtIsNullAndKindIsNullOrderByStartDateDesc(UUID userId);
    List<Loan> findByUserIdAndDeletedAtIsNullAndKindIsNotNullOrderByStartDateDesc(UUID userId);
    @org.springframework.data.jpa.repository.Query("""
            select l from Loan l where l.deletedAt is null and l.outstanding > 0 and l.openingTransactionId is not null
              and (l.frequency is not null or l.emi is not null)
              and not exists (select s.id from Schedule s where s.plan.loanId = l.id and s.plan.action <> 'PAYOUT')
            """)
    List<Loan> withoutPaymentSchedule();

    boolean existsByLegacySourceId(UUID id);
    Optional<Loan> findByUserIdAndRequestId(UUID userId, UUID requestId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from Loan l where l.id = :id and l.userId = :userId and l.deletedAt is null")
    Optional<Loan> findByIdAndUserId(UUID id, UUID userId);
}
