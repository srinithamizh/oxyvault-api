package in.srinithamizh.oxyvault.service;

import in.srinithamizh.oxyvault.audit.AuditEntry.Area;
import in.srinithamizh.oxyvault.audit.AuditLog;
import in.srinithamizh.oxyvault.dto.TransactionRequest;
import in.srinithamizh.oxyvault.entity.*;
import in.srinithamizh.oxyvault.entity.ExpensePlan.Status;
import in.srinithamizh.oxyvault.enums.CategoryType;
import in.srinithamizh.oxyvault.enums.Currency;
import in.srinithamizh.oxyvault.security.UserPrincipal;
import jakarta.persistence.EntityManager;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/plans")
@RequiredArgsConstructor
@Transactional
public class ExpensePlanController {
    private final EntityManager em;
    private final JdbcTemplate jdbc;
    private final FinanceChanges changes;
    private final TransactionService transactions;
    private final AuditLog audit;

    public record Name(@NotBlank @Size(max = 100) String name) {}
    public record NewItem(@NotBlank @Size(max = 200) String title, @NotNull CategoryType kind,
                          @NotNull @Positive @Digits(integer = 17, fraction = 2) BigDecimal total,
                          LocalDate dueDate, @Valid Posting advance) {}
    public record Posting(@NotNull @Positive @Digits(integer = 17, fraction = 2) BigDecimal amount,
                          @NotNull UUID sourceId, UUID paymentId, @NotNull UUID categoryId,
                          @Positive @Digits(integer = 17, fraction = 2) BigDecimal expectedRemaining) {}
    public record Plan(UUID id, String name, BigDecimal incomeReceived, BigDecimal expensePaid,
                       BigDecimal toReceive, BigDecimal toPay, Status status, Instant closedAt) {}
    public record ChangeStatus(@NotNull Status expectedStatus, @NotNull Status status) {}
    public record Entry(UUID id, UUID itemId, String description, BigDecimal amount, Instant createdAt,
                        String source, String category, CategoryType kind) {}
    public record Item(UUID id, String title, CategoryType kind, BigDecimal total, LocalDate dueDate,
                       BigDecimal remaining, List<Entry> entries, BigDecimal quote,
                       BigDecimal netPaid, BigDecimal refundDue, List<Adjustment> adjustments) {}
    public record Adjustment(UUID id, UUID itemId, Instant createdAt, BigDecimal previous, BigDecimal revised) {}
    private static final String COST_CHANGED = "Updated final cost";
    // Match only the numeric suffix of the existing immutable audit records, never the user-entered title.
    private static final java.util.regex.Pattern COST_CHANGE = java.util.regex.Pattern.compile(
            ": ([0-9]+(?:[.][0-9]+)?) to ([0-9]+(?:[.][0-9]+)?)$");
    public record Revision(@NotNull @PositiveOrZero @Digits(integer = 17, fraction = 2) BigDecimal finalTotal,
                           @NotNull BigDecimal expectedTotal, @NotNull BigDecimal expectedPaid) {}

    @GetMapping
    @Transactional(readOnly = true)
    public List<Plan> list(@AuthenticationPrincipal UserPrincipal user) {
        // Aggregate payments first so an advance and settlement only count the item total once.
        return jdbc.query("""
                select p.id, p.name, p.status, p.closed_at,
                       sum(case when i.kind = 'INCOME' then coalesce(t.paid, 0) else 0 end) as received,
                       sum(case when i.kind = 'EXPENSE' then coalesce(t.paid, 0) else 0 end) as paid,
                       sum(case when i.kind = 'INCOME' then i.total - coalesce(t.paid, 0)
                                else greatest(coalesce(t.paid, 0) - coalesce(i.final_total, i.total), 0) end) as receivable,
                       sum(case when i.kind = 'EXPENSE' then greatest(coalesce(i.final_total, i.total) - coalesce(t.paid, 0), 0)
                                else 0 end) as payable
                from expense_plans p
                left join plan_items i on i.plan_id = p.id
                left join (
                    select x.plan_item_id, sum(case when c.type = pi.kind then x.amount else -x.amount end) as paid
                    from transactions x join categories c on c.id = x.category_id
                    join plan_items pi on pi.id = x.plan_item_id
                    where x.user_id = ? group by x.plan_item_id
                ) t on t.plan_item_id = i.id
                where p.user_id = ?
                group by p.id, p.name, p.status, p.closed_at order by p.closed_at nulls first, p.name, p.id
                """, (rs, row) -> new Plan(rs.getObject("id", UUID.class), rs.getString("name"),
                        rs.getBigDecimal("received"), rs.getBigDecimal("paid"),
                        rs.getBigDecimal("receivable"), rs.getBigDecimal("payable"),
                        Status.valueOf(rs.getString("status")), Optional.ofNullable(rs.getTimestamp("closed_at")).map(java.sql.Timestamp::toInstant).orElse(null)), user.getId(), user.getId());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Plan create(@AuthenticationPrincipal UserPrincipal user, @Valid @RequestBody Name input) {
        changes.mark(user.getId());
        var plan = new ExpensePlan();
        plan.name = input.name().strip();
        plan.user = em.getReference(User.class, user.getId());
        em.persist(plan);
        audit.record(user.getId(), Area.FINANCE, "Created expense plan", plan.id, plan.name);
        return new Plan(plan.id, plan.name, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, plan.status, null);
    }

    @PutMapping("/{id}/status")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changeStatus(@AuthenticationPrincipal UserPrincipal user, @PathVariable UUID id,
                             @Valid @RequestBody ChangeStatus input) {
        changes.mark(user.getId());
        var plan = owned(user.getId(), id);
        if (plan.status != input.expectedStatus() || plan.isActive() == (input.status() == Status.ACTIVE))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Plan status changed. Refresh and try again.");
        plan.status = input.status();
        plan.closedAt = plan.isActive() ? null : Instant.now();
        String action = switch (plan.status) {
            case ACTIVE -> "Reopened expense plan";
            case COMPLETED -> "Completed expense plan";
            case CANCELLED -> "Cancelled expense plan";
        };
        audit.record(user.getId(), Area.FINANCE, action, id, plan.name);
    }

    private ExpensePlan activePlan(UUID owner, UUID id) {
        var plan = owned(owner, id);
        if (!plan.isActive())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Reopen this plan before making changes.");
        return plan;
    }

    @PutMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void rename(@AuthenticationPrincipal UserPrincipal user, @PathVariable UUID id,
                       @Valid @RequestBody Name input) {
        changes.mark(user.getId());
        var plan = activePlan(user.getId(), id);
        String name = input.name().strip();
        if (name.equals(plan.name)) return;
        // Keep generated references current without overwriting notes edited in Reports.
        em.createQuery("""
                update Transaction t set t.additionalInfo = :newNote
                where t.user.id = :owner and t.additionalInfo = :oldNote
                and t.planItem.id in (select i.id from PlanItem i where i.plan = :plan)
                """).setParameter("owner", user.getId()).setParameter("plan", plan)
                .setParameter("oldNote", "Expense plan: " + plan.name)
                .setParameter("newNote", "Expense plan: " + name).executeUpdate();
        audit.record(user.getId(), Area.FINANCE, "Renamed expense plan", id, plan.name + " to " + name);
        plan.name = name;
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal UserPrincipal user, @PathVariable UUID id) {
        changes.mark(user.getId());
        var plan = owned(user.getId(), id);
        // Detach posted entries before removing the planning data. Their balance effects remain intact.
        em.createQuery("""
                update Transaction t set t.planItem = null where t.user.id = :owner
                and t.planItem.id in (select i.id from PlanItem i where i.plan = :plan)
                """).setParameter("owner", user.getId()).setParameter("plan", plan).executeUpdate();
        em.createQuery("delete from PlanItem i where i.plan = :plan").setParameter("plan", plan).executeUpdate();
        em.remove(plan);
        audit.record(user.getId(), Area.FINANCE, "Deleted expense plan", id, plan.name);
    }

    private ExpensePlan owned(UUID owner, UUID id) {
        var plan = em.createQuery("from ExpensePlan p where p.id = :id and p.user.id = :owner", ExpensePlan.class)
                .setParameter("id", id).setParameter("owner", owner).getSingleResultOrNull();
        if (plan == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Expense plan not found.");
        return plan;
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public List<Item> items(@AuthenticationPrincipal UserPrincipal user, @PathVariable UUID id) {
        var plan = owned(user.getId(), id);
        var items = em.createQuery("from PlanItem i where i.plan = :plan order by i.dueDate nulls last, i.title", PlanItem.class)
                .setParameter("plan", plan).getResultList();
        var entries = em.createQuery("""
                select t.id, t.planItem.id, t.description, t.amount, t.createdAt, t.source.name, t.category.name, t.category.type
                from Transaction t where t.planItem.plan = :plan and t.user.id = :owner order by t.createdAt desc
                """, Entry.class).setParameter("plan", plan).setParameter("owner", user.getId())
                .getResultList().stream().collect(Collectors.groupingBy(Entry::itemId));
        var adjustments = em.createQuery("""
                select a from AuditEntry a join PlanItem i on i.id = a.targetId
                where i.plan = :plan and a.ownerId = :owner and a.action = :action
                order by a.occurredAt desc
                """, in.srinithamizh.oxyvault.audit.AuditEntry.class)
                .setParameter("plan", plan).setParameter("owner", user.getId()).setParameter("action", COST_CHANGED)
                .getResultList().stream().<Adjustment>mapMulti((event, out) -> {
                    var match = COST_CHANGE.matcher(Objects.toString(event.getDetail(), ""));
                    if (match.find()) {
                        out.accept(new Adjustment(event.getId(), event.getTargetId(), event.getOccurredAt(),
                                new BigDecimal(match.group(1)), new BigDecimal(match.group(2))));
                    }
                }).collect(Collectors.groupingBy(Adjustment::itemId));
        return items.stream().map(i -> {
            var payments = entries.getOrDefault(i.id, List.of());
            var paid = payments.stream().map(e -> e.kind() == i.kind ? e.amount() : e.amount().negate()).reduce(BigDecimal.ZERO, BigDecimal::add);
            var delta = i.effectiveTotal().subtract(paid);
            return new Item(i.id, i.title, i.kind, i.effectiveTotal(), i.dueDate, delta.max(BigDecimal.ZERO),
                    payments, i.total, paid, delta.negate().max(BigDecimal.ZERO), adjustments.getOrDefault(i.id, List.of()));
        }).toList();
    }

    @PostMapping("/{id}/items")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, UUID> add(@AuthenticationPrincipal UserPrincipal user, @PathVariable UUID id,
                                 @Valid @RequestBody NewItem input) {
        changes.mark(user.getId());
        var item = new PlanItem();
        item.plan = activePlan(user.getId(), id);
        item.title = input.title().strip();
        item.kind = input.kind();
        item.total = input.total();
        item.dueDate = input.dueDate();
        em.persist(item);
        if (input.advance() != null) {
            if (input.advance().amount().compareTo(item.total) > 0)
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Advance exceeds the total.");
            post(user.getId(), item, input.advance());
        }
        audit.record(user.getId(), Area.FINANCE, "Added plan item", item.id, item.title);
        return Map.of("id", item.id);
    }

    @PostMapping("/{id}/items/{itemId}/settle")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void settle(@AuthenticationPrincipal UserPrincipal user, @PathVariable UUID id,
                       @PathVariable UUID itemId, @Valid @RequestBody Posting input) {
        // Serialize with all ledger writes, including deletions made from Reports on another device.
        changes.mark(user.getId());
        var item = findItem(user, id, itemId);
        var remaining = item.effectiveTotal().subtract(netPaid(item));
        // Older clients only submit full settlements. Partial payments must match the displayed balance.
        var expected = input.expectedRemaining() == null ? input.amount() : input.expectedRemaining();
        if (remaining.compareTo(expected) != 0)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Outstanding amount changed. Refresh this plan.");
        if (input.amount().compareTo(remaining) > 0)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Payment exceeds the amount due.");
        post(user.getId(), item, input);
        audit.record(user.getId(), Area.FINANCE, input.amount().compareTo(remaining) == 0
                ? "Settled plan item" : "Recorded partial payment", item.id, item.title);
    }

    private PlanItem findItem(UserPrincipal user, UUID id, UUID itemId) {
        var plan = activePlan(user.getId(), id);
        var item = em.createQuery("from PlanItem i where i.plan = :plan and i.id = :id", PlanItem.class)
                .setParameter("plan", plan).setParameter("id", itemId).getSingleResultOrNull();
        if (item == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Plan item not found.");
        return item;
    }

    private BigDecimal netPaid(PlanItem item) {
        return em.createQuery("""
                select coalesce(sum(case when t.category.type = :kind then t.amount else -t.amount end), 0)
                from Transaction t where t.planItem = :item
                """, BigDecimal.class).setParameter("item", item).setParameter("kind", item.kind).getSingleResult();
    }

    @PostMapping("/{id}/items/{itemId}/final-total")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revise(@AuthenticationPrincipal UserPrincipal user, @PathVariable UUID id,
                       @PathVariable UUID itemId, @Valid @RequestBody Revision input) {
        changes.mark(user.getId());
        var item = findItem(user, id, itemId);
        if (item.kind != CategoryType.EXPENSE || input.finalTotal().compareTo(item.total) > 0)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter an expense total within the original quote.");
        if (item.effectiveTotal().compareTo(input.expectedTotal()) != 0 || netPaid(item).compareTo(input.expectedPaid()) != 0)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Item changed. Reopen this item.");
        if (item.effectiveTotal().compareTo(input.finalTotal()) == 0) return;
        audit.record(user.getId(), Area.FINANCE, COST_CHANGED, item.id,
                item.title + ": " + item.effectiveTotal().toPlainString() + " to " + input.finalTotal().toPlainString());
        item.finalTotal = input.finalTotal();
    }

    @PostMapping("/{id}/items/{itemId}/refund")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void refund(@AuthenticationPrincipal UserPrincipal user, @PathVariable UUID id,
                       @PathVariable UUID itemId, @Valid @RequestBody Posting input) {
        changes.mark(user.getId());
        var item = findItem(user, id, itemId);
        var due = netPaid(item).subtract(item.effectiveTotal());
        if (item.kind != CategoryType.EXPENSE || input.expectedRemaining() == null || due.compareTo(input.expectedRemaining()) != 0)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Refund balance changed. Reopen this item.");
        if (input.amount().compareTo(due) > 0)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Refund exceeds the overpayment.");
        var request = new TransactionRequest("Refund: " + item.title, input.amount(), input.sourceId(), input.paymentId(),
                input.categoryId(), Currency.INR, "Expense plan: " + item.plan.name);
        var created = transactions.createForLockedOwner(user.getId(), request, null, CategoryType.INCOME);
        em.find(Transaction.class, created.id()).setPlanItem(item);
        audit.record(user.getId(), Area.FINANCE, "Received vendor refund", item.id, item.title);
    }

    private void post(UUID owner, PlanItem item, Posting input) {
        var request = new TransactionRequest(item.title, input.amount(), input.sourceId(), input.paymentId(),
                input.categoryId(), Currency.INR, "Expense plan: " + item.plan.name);
        var created = transactions.createForLockedOwner(owner, request, null, item.kind);
        em.find(Transaction.class, created.id()).setPlanItem(item);
    }
}
