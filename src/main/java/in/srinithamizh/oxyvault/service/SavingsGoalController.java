package in.srinithamizh.oxyvault.service;

import in.srinithamizh.oxyvault.audit.AuditEntry.Area;
import in.srinithamizh.oxyvault.audit.AuditLog;
import in.srinithamizh.oxyvault.entity.SavingsGoal;
import in.srinithamizh.oxyvault.entity.SavingsMovement;
import in.srinithamizh.oxyvault.security.UserPrincipal;
import jakarta.persistence.EntityManager;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/savings-goals")
@RequiredArgsConstructor
@Transactional
public class SavingsGoalController {
    private final EntityManager em;
    private final FinanceChanges changes;
    private final SavingsBalances balances;
    private final AuditLog audit;

    public record Details(@NotBlank @Size(max=100) String name,
                          @NotNull @Positive @Digits(integer=17,fraction=2) BigDecimal target,
                          LocalDate deadline) {}
    public record Movement(@NotNull @Positive @Digits(integer=17,fraction=2) BigDecimal amount,
                           @NotNull Boolean withdraw) {}
    public record Portfolio(BigDecimal liquid, BigDecimal reserved, List<SavingsGoal> goals) {}

    @GetMapping
    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Portfolio list(@AuthenticationPrincipal UserPrincipal user) {
        UUID owner = user.getId();
        var goals = em.createQuery("""
                from SavingsGoal where ownerId=:owner order by archived, deadline nulls last, name, id
                """,SavingsGoal.class).setParameter("owner",owner).getResultList();
        var reserved = goals.stream().map(goal -> goal.saved).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Portfolio(balances.liquid(owner), reserved, goals);
    }

    private SavingsGoal owned(UUID owner, UUID id) {
        var goal = em.find(SavingsGoal.class,id);
        if (goal == null || !owner.equals(goal.ownerId)) throw new ResponseStatusException(NOT_FOUND,"Goal not found.");
        return goal;
    }

    private SavingsGoal locked(UUID owner, UUID id, long version) {
        changes.mark(owner);
        var goal = owned(owner,id);
        if (goal.version != version || goal.archived)
            throw new ResponseStatusException(CONFLICT,"Goal changed. Reopen it to review the latest values.");
        return goal;
    }

    private SavingsGoal save(SavingsGoal goal, Details input) {
        if (input.target().compareTo(goal.saved)<0)
            throw new ResponseStatusException(BAD_REQUEST,"Release excess savings before reducing the target.");
        if (input.deadline()!=null && (input.deadline().getYear()<1900 || input.deadline().getYear()>9999))
            throw new ResponseStatusException(BAD_REQUEST,"Invalid deadline.");
        boolean created = goal.id==null;
        goal.name = input.name().strip();
        goal.target = input.target();
        goal.deadline = input.deadline();
        if (created) em.persist(goal);
        em.flush();
        audit.record(goal.ownerId,Area.FINANCE,created ? "Created savings goal" : "Edited savings goal",
                goal.id,goal.name+" · "+goal.target);
        return goal;
    }

    @PostMapping
    @ResponseStatus(CREATED)
    public SavingsGoal create(@AuthenticationPrincipal UserPrincipal user, @Valid @RequestBody Details input) {
        changes.mark(user.getId());
        var goal = new SavingsGoal();
        goal.ownerId = user.getId();
        return save(goal,input);
    }

    @PutMapping("/{id}")
    public SavingsGoal edit(@AuthenticationPrincipal UserPrincipal user, @PathVariable UUID id,
                            @RequestParam long version, @Valid @RequestBody Details input) {
        return save(locked(user.getId(),id,version),input);
    }

    @GetMapping("/{id}/history")
    @Transactional(readOnly=true)
    public List<SavingsMovement> history(@AuthenticationPrincipal UserPrincipal user, @PathVariable UUID id) {
        owned(user.getId(),id);
        return em.createQuery("from SavingsMovement where goalId=:id order by createdAt desc, id",SavingsMovement.class)
                .setParameter("id",id).getResultList();
    }

    @PostMapping("/{id}/movements")
    public SavingsGoal move(@AuthenticationPrincipal UserPrincipal user, @PathVariable UUID id,
                            @RequestParam long version, @Valid @RequestBody Movement input) {
        var owner = user.getId();
        var goal = locked(owner,id,version);
        var delta = input.withdraw() ? input.amount().negate() : input.amount();
        var next = goal.saved.add(delta);
        if (next.signum()<0 || next.compareTo(goal.target)>0)
            throw new ResponseStatusException(BAD_REQUEST,"Amount exceeds savings or the remaining target.");
        if (!input.withdraw() && balances.reserved(owner).add(delta).compareTo(balances.liquid(owner))>0)
            throw new ResponseStatusException(CONFLICT,"Insufficient unreserved cash and bank balances.");
        goal.saved = next;
        var entry = new SavingsMovement();
        entry.goalId = id;
        entry.createdAt = Instant.now();
        entry.amount = delta;
        em.persist(entry);
        em.flush();
        audit.record(owner,Area.FINANCE,input.withdraw() ? "Released savings" : "Added savings",id,goal.name+" · "+delta);
        return goal;
    }

    @PostMapping("/{id}/archive")
    @ResponseStatus(NO_CONTENT)
    public void archive(@AuthenticationPrincipal UserPrincipal user, @PathVariable UUID id, @RequestParam long version) {
        var goal = locked(user.getId(),id,version);
        if (goal.saved.signum()!=0) throw new ResponseStatusException(CONFLICT,"Release savings before archiving.");
        goal.archived = true;
        audit.record(user.getId(),Area.FINANCE,"Archived savings goal",id,goal.name);
    }
}
