package in.srinithamizh.oxyvault.schedule;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import java.time.Instant;
import java.util.*;

interface ScheduleRepository extends JpaRepository<Schedule, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Schedule> findByIdAndOwnerId(UUID id, UUID ownerId);
    List<Schedule> findByOwnerIdAndPlanLoanIdAndActiveTrue(UUID ownerId, UUID loanId);
    List<Schedule> findByOwnerIdAndActiveTrueOrderByNextRun(UUID ownerId);

    @Query("""
            select s from Schedule s where s.ownerId=:owner and s.active=true and s.dueDate<=:through
            and s.plan.action in :actions
            """)
    List<Schedule> dueForSpending(UUID owner, java.time.LocalDate through, Set<Schedule.Action> actions);
    List<Schedule> findByOwnerIdAndFailureIsNotNullOrderByNextRun(UUID ownerId);
    boolean existsByOwnerIdAndActiveTrueAndPlanSourceId(UUID owner, UUID source);
    boolean existsByOwnerIdAndActiveTrueAndPlanCategoryId(UUID owner, UUID category);
    boolean existsByOwnerIdAndActiveTrueAndPlanPaymentId(UUID owner, UUID payment);
    boolean existsByOwnerIdAndFailureIsNotNull(UUID ownerId);
    Optional<Schedule> findByOwnerIdAndPlanLoanIdAndPlanActionAndActiveTrue(UUID ownerId, UUID loanId, Schedule.Action action);
    boolean existsByOwnerIdAndPlanLoanIdAndPlanAction(UUID ownerId, UUID loanId, Schedule.Action action);
    @Query("""
        select count(s) > 0 from Schedule s where s.ownerId = :owner and s.plan.loanId = :loan
        and s.plan.action = :action and s.active = true and s.id <> :excluded
        """)
    boolean hasOtherActive(UUID owner, UUID loan, Schedule.Action action, UUID excluded);
    List<Schedule> findTop100ByActiveTrueAndFailureIsNullAndNextRunLessThanEqualOrderByNextRun(Instant now);
}

interface EventRepository extends JpaRepository<PostingEvent, UUID> {
    List<PostingEvent> findTop50ByOwnerIdOrderByRecordedDesc(UUID ownerId);
    Optional<PostingEvent> findFirstByOwnerIdOrderByRecordedDesc(UUID ownerId);
}
