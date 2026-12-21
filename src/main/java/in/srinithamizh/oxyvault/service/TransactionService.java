package in.srinithamizh.oxyvault.service;

import in.srinithamizh.oxyvault.audit.AuditLog;
import in.srinithamizh.oxyvault.audit.AuditEntry.Area;
import in.srinithamizh.oxyvault.dto.LoanRequest;
import in.srinithamizh.oxyvault.entity.Loan;
import in.srinithamizh.oxyvault.enums.Currency;
import in.srinithamizh.oxyvault.enums.SourceType;
import in.srinithamizh.oxyvault.dto.TransactionRequest;
import in.srinithamizh.oxyvault.dto.TransactionResponse;
import in.srinithamizh.oxyvault.entity.Category;
import in.srinithamizh.oxyvault.entity.PaymentMethod;
import in.srinithamizh.oxyvault.entity.Source;
import in.srinithamizh.oxyvault.entity.Transaction;
import in.srinithamizh.oxyvault.entity.User;
import in.srinithamizh.oxyvault.enums.CategoryType;
import in.srinithamizh.oxyvault.exception.CategoryNotFoundException;
import in.srinithamizh.oxyvault.exception.InsufficientSourceBalanceException;
import in.srinithamizh.oxyvault.exception.PaymentMethodNotFoundException;
import in.srinithamizh.oxyvault.exception.SourceNotFoundException;
import in.srinithamizh.oxyvault.exception.TransactionNotFoundException;
import in.srinithamizh.oxyvault.exception.UserNotFoundException;
import in.srinithamizh.oxyvault.repository.CategoryRepository;
import in.srinithamizh.oxyvault.repository.PaymentMethodRepository;
import in.srinithamizh.oxyvault.repository.SourceRepository;
import in.srinithamizh.oxyvault.repository.TransactionRepository;
import in.srinithamizh.oxyvault.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import in.srinithamizh.oxyvault.dto.TransactionPage;
import in.srinithamizh.oxyvault.dto.StatementPage;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import in.srinithamizh.oxyvault.dto.TransactionPage.DailyTotals;
import org.springframework.data.domain.Page;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class TransactionService {
    private final AuditLog audit;
    private final FinanceChanges changes;

    private final EntityManager entityManager;
    private final in.srinithamizh.oxyvault.repository.LoanRepository loans;
    private final TransactionRepository transactionRepository;
    private final SourceRepository sourceRepository;
    private final PaymentMethodRepository paymentMethodRepository;
    private final CategoryRepository categoryRepository;
    private final UserRepository userRepository;

    private Specification<Transaction> reportFilter(UUID userId, UUID sourceId, UUID paymentId,
                                                      UUID categoryId, CategoryType type, Instant from, Instant to) {
        return (root, query, criteriaBuilder) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(criteriaBuilder.equal(root.get("user").get("id"), userId));
            if (sourceId != null) {
                predicates.add(criteriaBuilder.equal(root.get("source").get("id"), sourceId));
            }
            if (paymentId != null) {
                predicates.add(criteriaBuilder.equal(root.get("payment").get("id"), paymentId));
            }
            if (categoryId != null) {
                predicates.add(criteriaBuilder.equal(root.get("category").get("id"), categoryId));
            }
            if (type != null) {
                predicates.add(criteriaBuilder.equal(root.get("category").get("type"), type));
            }
            if (from != null) {
                predicates.add(criteriaBuilder.greaterThanOrEqualTo(root.get("createdAt"), from));
            }
            if (to != null) {
                predicates.add(criteriaBuilder.lessThanOrEqualTo(root.get("createdAt"), to));
            }
            return criteriaBuilder.and(predicates.toArray(Predicate[]::new));
        };
    }

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public StatementPage statement(UUID userId, UUID sourceId, UUID paymentId, UUID categoryId,
                                   CategoryType type, Instant from, Instant to, int page) {
        final int size = 500;
        if (page < 0 || page > Integer.MAX_VALUE / size || (from != null && to != null && from.isAfter(to))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid statement range.");
        }
        var revision = entityManager.createQuery("select u.financeRevision from User u where u.id = :owner", Long.class)
                .setParameter("owner", userId).getSingleResult();
        var cb = entityManager.getCriteriaBuilder();
        var query = cb.createTupleQuery();
        var tx = query.from(Transaction.class);
        var kind = tx.get("category").<CategoryType>get("type");
        var date = tx.<Instant>get("createdAt");
        var filter = reportFilter(userId, sourceId, paymentId, categoryId, type, from, to);
        query.select(cb.tuple(date, kind, tx.get("description"), tx.get("amount"),
                        tx.get("source").get("name"), tx.get("category").get("name"), tx.get("payment").get("name")))
                .where(filter.toPredicate(tx, query, cb))
                .orderBy(cb.asc(date), cb.desc(kind), cb.asc(tx.get("id")));
        var results = entityManager.createQuery(query).setFirstResult(page * size).setMaxResults(size + 1).getResultList();
        var rows = results.stream().limit(size).map(row -> new StatementPage.Row(
                row.get(0, Instant.class), row.get(1, CategoryType.class), row.get(2, String.class),
                row.get(3, BigDecimal.class).setScale(2).toPlainString(), row.get(4, String.class),
                row.get(5, String.class), row.get(6, String.class))).toList();
        return new StatementPage(revision.toString(), results.size() > size, rows);
    }

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public TransactionPage getTransactions(
            UUID userId,
            UUID sourceId,
            UUID paymentId,
            UUID categoryId,
            CategoryType type,
            Instant from,
            Instant to,
            int page,
            int size,
            ZoneId zone
    ) {
        PageRequest pageable = PageRequest.of(
                page,
                size,
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))
        );
        var specification = reportFilter(userId, sourceId, paymentId, categoryId, type, from, to);

        log.debug("Listing transactions page={} size={} sourceFilter={} paymentFilter={} categoryFilter={} type={} fromFilter={} toFilter={}",
                page, size, sourceId != null, paymentId != null, categoryId != null, type, from != null, to != null);
        var entries = transactionRepository.findAll(specification, pageable);
        var kinds = loans.kindsFor(userId, entries.stream().map(Transaction::getLoanId)
                .filter(java.util.Objects::nonNull).distinct().toList());
        var result = entries.map(t -> toResponse(t, t.getLoanId() == null ? null : kinds.get(t.getLoanId())));
        log.debug("Listed transactions returned={} total={}", result.getNumberOfElements(), result.getTotalElements());
        // Reuse the owner and filter predicates without paging the aggregate.
        var cb = entityManager.getCriteriaBuilder();
        var totals = cb.createTupleQuery();
        var transaction = totals.from(Transaction.class);
        var kind = transaction.get("category").<CategoryType>get("type");
        var createdAt = transaction.<Instant>get("createdAt");
        totals.select(cb.tuple(kind, cb.sum(transaction.<BigDecimal>get("amount")),
                        cb.least(createdAt), cb.greatest(createdAt)))
                .where(specification.toPredicate(transaction, totals, cb))
                .groupBy(kind);

        BigDecimal income = BigDecimal.ZERO;
        BigDecimal expense = BigDecimal.ZERO;
        Instant first = null;
        Instant last = null;
        for (var row : entityManager.createQuery(totals).getResultList()) {
            Instant start = row.get(2, Instant.class);
            Instant end = row.get(3, Instant.class);
            if (first == null || start.isBefore(first)) first = start;
            if (last == null || end.isAfter(last)) last = end;
            switch (row.get(kind)) {
                case INCOME -> income = row.get(1, BigDecimal.class);
                case EXPENSE -> expense = row.get(1, BigDecimal.class);
            }
        }
        var metadata = new TransactionPage.Metadata(result.getSize(), result.getNumber(),
                result.getTotalElements(), result.getTotalPages());
        return new TransactionPage(result.getContent(), metadata, income, expense, first, last,
                dailyTotals(entries, specification, zone));
    }

    private Map<String, DailyTotals> dailyTotals(Page<Transaction> entries,
                                                  Specification<Transaction> filters, ZoneId zone) {
        Map<String, DailyTotals> totals = new HashMap<>();
        for (Transaction entry : entries) {
            String day = entry.getCreatedAt().atZone(zone).toLocalDate().toString();
            DailyTotals current = totals.getOrDefault(day, new DailyTotals(BigDecimal.ZERO, BigDecimal.ZERO));
            totals.put(day, switch (entry.getCategory().getType()) {
                case INCOME -> new DailyTotals(current.income().add(entry.getAmount()), current.expense());
                case EXPENSE -> new DailyTotals(current.income(), current.expense().add(entry.getAmount()));
            });
        }
        if (entries.isEmpty()) return totals;

        // Only the newest and oldest dates can be split by a page boundary.
        var dates = new java.util.HashSet<LocalDate>();
        if (entries.hasPrevious()) dates.add(entries.getContent().getFirst().getCreatedAt().atZone(zone).toLocalDate());
        if (entries.hasNext()) dates.add(entries.getContent().getLast().getCreatedAt().atZone(zone).toLocalDate());
        for (LocalDate day : dates) {
            var cb = entityManager.getCriteriaBuilder();
            var query = cb.createTupleQuery();
            var tx = query.from(Transaction.class);
            var kind = tx.get("category").<CategoryType>get("type");
            var date = tx.<Instant>get("createdAt");
            query.select(cb.tuple(kind, cb.sum(tx.<BigDecimal>get("amount"))))
                    .where(filters.toPredicate(tx, query, cb),
                            cb.greaterThanOrEqualTo(date, day.atStartOfDay(zone).toInstant()),
                            cb.lessThan(date, day.plusDays(1).atStartOfDay(zone).toInstant()))
                    .groupBy(kind);
            BigDecimal income = BigDecimal.ZERO;
            BigDecimal expense = BigDecimal.ZERO;
            for (var row : entityManager.createQuery(query).getResultList()) {
                if (row.get(kind) == CategoryType.INCOME) income = row.get(1, BigDecimal.class);
                else expense = row.get(1, BigDecimal.class);
            }
            totals.put(day.toString(), new DailyTotals(income, expense));
        }
        return totals;
    }

    @Transactional
    public TransactionResponse createTransaction(UUID userId, TransactionRequest request) {
        return createTransaction(userId, request, null, null);
    }

    @Transactional
    public TransactionResponse createTransaction(UUID userId, TransactionRequest request, Instant scheduledAt,
                                                 CategoryType expectedType) {
        changes.mark(userId);
        return createForLockedOwner(userId, request, scheduledAt, expectedType);
    }

    TransactionResponse createForLockedOwner(UUID userId, TransactionRequest request, Instant scheduledAt,
                                              CategoryType expectedType) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new UserNotFoundException("User not found"));
        Source source = lockOwnedSources(userId, List.of(request.sourceId())).get(request.sourceId());
        PaymentMethod payment = resolvePayment(source, request.paymentId(), userId);
        Category category = findOwnedCategory(request.categoryId(), userId);
        if (expectedType != null && category.getType() != expectedType) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Category type has changed.");
        }
        applyBalanceChange(source, transactionBalanceEffect(request.amount(), category.getType()));

        Transaction transaction = Transaction.builder()
                .user(user)
                .createdAt(scheduledAt)
                .description(request.description().trim())
                .amount(request.amount())
                .source(source)
                .payment(payment)
                .category(category)
                .currency(request.currency())
                .additionalInfo(request.additionalInfo())
                .build();
        Transaction savedTransaction = transactionRepository.save(transaction);
        audit.record(userId, Area.FINANCE, "Created transaction", savedTransaction.getId(),
                auditSummary(savedTransaction));
        log.info("Created transaction id={} for user id={}", savedTransaction.getId(), userId);
        return toResponse(savedTransaction);
    }

    @Transactional
    public TransactionResponse updateTransaction(UUID userId, UUID transactionId, TransactionRequest request) {
        changes.mark(userId);
        Transaction transaction = transactionRepository.findByIdAndUserIdForUpdate(transactionId, userId)
                .orElseThrow(() -> new TransactionNotFoundException("Transaction not found"));
        requireManual(transaction);
        if (transaction.getPlanItem() != null &&
                (transaction.getAmount().compareTo(request.amount()) != 0 ||
                        findOwnedCategory(request.categoryId(), userId).getType() != transaction.getCategory().getType())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Delete this payment to reopen the amount in Expense Plans before changing its amount or type.");
        }
        String before = auditSummary(transaction);
        Source oldSource = transaction.getSource();
        Category oldCategory = transaction.getCategory();
        Map<UUID, Source> sources = lockOwnedSources(userId, List.of(oldSource.getId(), request.sourceId()));
        Source newSource = sources.get(request.sourceId());
        PaymentMethod payment = resolvePayment(newSource, request.paymentId(), userId);
        Category category = findOwnedCategory(request.categoryId(), userId);

        BigDecimal oldBalanceEffect = transactionBalanceEffect(transaction.getAmount(), oldCategory.getType());
        BigDecimal newBalanceEffect = transactionBalanceEffect(request.amount(), category.getType());
        if (oldSource.getId().equals(newSource.getId())) {
            applyBalanceChange(newSource, newBalanceEffect.subtract(oldBalanceEffect));
        } else {
            applyBalanceChange(oldSource, oldBalanceEffect.negate());
            applyBalanceChange(newSource, newBalanceEffect);
        }

        transaction.setDescription(request.description().trim());
        transaction.setAmount(request.amount());
        transaction.setSource(newSource);
        transaction.setPayment(payment);
        transaction.setCategory(category);
        transaction.setCurrency(request.currency());
        transaction.setAdditionalInfo(request.additionalInfo());
        String after = auditSummary(transaction);
        audit.record(userId, Area.FINANCE, "Updated transaction", transaction.getId(),
                before.equals(after) ? after : before + " → " + after);
        log.info("Updated transaction id={} for user id={}", transactionId, userId);
        return toResponse(transaction);
    }

    @Transactional
    public void deleteTransaction(UUID userId, UUID transactionId) {
        changes.mark(userId);
        Transaction transaction = transactionRepository.findByIdAndUserIdForUpdate(transactionId, userId)
                .orElseThrow(() -> new TransactionNotFoundException("Transaction not found"));
        requireManual(transaction);
        if (transaction.getPlanItem() != null && transaction.getCategory().getType() == CategoryType.EXPENSE) {
            var net = entityManager.createQuery("""
                    select sum(case when t.category.type = :expense then t.amount else -t.amount end)
                    from Transaction t where t.planItem = :item
                    """, BigDecimal.class).setParameter("expense", CategoryType.EXPENSE)
                    .setParameter("item", transaction.getPlanItem()).getSingleResult();
            if (net.compareTo(transaction.getAmount()) < 0)
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Remove the related refund before deleting this payment.");
        }
        Source source = lockOwnedSources(userId, List.of(transaction.getSource().getId()))
                .get(transaction.getSource().getId());
        BigDecimal balanceEffect = transactionBalanceEffect(transaction.getAmount(), transaction.getCategory().getType());
        applyBalanceChange(source, balanceEffect.negate());
        transactionRepository.delete(transaction);
        audit.record(userId, Area.FINANCE, "Deleted transaction", transaction.getId(),
                auditSummary(transaction));
        log.info("Deleted transaction id={} for user id={}", transactionId, userId);
    }

    private static String auditSummary(Transaction transaction) {
        return transaction.getCurrency() + " " + transaction.getAmount().toPlainString()
                + " · " + transaction.getSource().getName() + " · " + transaction.getCategory().getName();
    }

    Transaction postLoan(Loan loan, LoanRequest.Movement movement, boolean income, String label,
                         BigDecimal amount, BigDecimal interest) {
        UUID owner = loan.getUserId();
        User user = userRepository.getReferenceById(owner);
        Source source = lockOwnedSources(owner, List.of(movement.sourceId())).get(movement.sourceId());
        if (source.getType() != SourceType.CASH && source.getType() != SourceType.BANK) {
            throw new in.srinithamizh.oxyvault.exception.TransactionReferenceConflictException(
                    "Choose a cash or bank account.");
        }
        PaymentMethod method = resolvePayment(source, movement.paymentId(), owner);
        CategoryType type = income ? CategoryType.INCOME : CategoryType.EXPENSE;
        Category category = categoryRepository.findFirstByUserIdAndTypeAndName(owner, type, label)
                .orElseGet(() -> categoryRepository.save(Category.builder().user(user).name(label).type(type).build()));
        applyBalanceChange(source, transactionBalanceEffect(amount, type));
        Instant timestamp = movement.scheduledAt() != null ? movement.scheduledAt() : movement.date().equals(java.time.LocalDate.now(movement.timeZone()))
                ? Instant.now() : movement.date().atTime(12, 0).atZone(movement.timeZone()).toInstant();
        Transaction entry = transactionRepository.save(Transaction.builder()
                .user(user).source(source).payment(method).category(category).currency(Currency.INR)
                .loanId(loan.getId()).loanInterest(interest).description(label + " · " + loan.getName())
                .additionalInfo(movement.notes()).amount(amount).createdAt(timestamp).build());
        log.info("Posted loan transaction id={} loanId={}", entry.getId(), loan.getId());
        return entry;
    }

    private void requireManual(Transaction transaction) {
        if (transaction.getPlanItem() != null && !transaction.getPlanItem().isPlanActive()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Reopen the expense plan before changing this transaction.");
        }
        if (transaction.getLoanId() != null) {
            throw new in.srinithamizh.oxyvault.exception.TransactionReferenceConflictException(
                    "Loan transactions are managed in Credits / Debits.");
        }
    }

    private Map<UUID, Source> lockOwnedSources(UUID userId, List<UUID> sourceIds) {
        Map<UUID, Source> sources = new HashMap<>();
        sourceIds.stream().distinct().sorted(Comparator.naturalOrder()).forEach(sourceId ->
                sources.put(
                        sourceId,
                        sourceRepository.findByIdAndUserIdForUpdate(sourceId, userId)
                                .orElseThrow(() -> new SourceNotFoundException("Source not found"))
                )
        );
        sources.values().forEach(Source::requireActive);
        return sources;
    }

    private PaymentMethod resolvePayment(Source source, UUID paymentId, UUID userId) {
        if (paymentId == null) {
            if (source.getType() != SourceType.CASH) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a payment method.");
            }
            return paymentMethodRepository.findFirstByUserIdAndNameIgnoreCase(userId, "Cash")
                    .orElseGet(() -> paymentMethodRepository.save(PaymentMethod.builder()
                            .user(source.getUser()).name("Cash").build()));
        }
        PaymentMethod method = paymentMethodRepository.findByIdAndUserId(paymentId, userId)
                .orElseThrow(() -> new PaymentMethodNotFoundException("Payment method not found"));
        if (source.getType() == SourceType.CASH && !"Cash".equalsIgnoreCase(method.getName().trim())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cash accounts require the Cash payment method.");
        }
        return method;
    }

    private Category findOwnedCategory(UUID categoryId, UUID userId) {
        return categoryRepository.findByIdAndUserIdForUpdate(categoryId, userId)
                .orElseThrow(() -> new CategoryNotFoundException("Category not found"));
    }

    private void applyBalanceChange(Source source, BigDecimal change) {
        BigDecimal updatedBalance = source.getBalance().add(change);
        if (updatedBalance.compareTo(new BigDecimal("100000000000000000")) >= 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Source balance exceeds the supported range.");
        }
        if (updatedBalance.signum() < 0) {
            throw new InsufficientSourceBalanceException(
                    "Insufficient balance in the selected source to record this transaction."
            );
        }
        source.setBalance(updatedBalance);
        sourceRepository.saveAndFlush(source);
    }

    private static BigDecimal transactionBalanceEffect(BigDecimal amount, CategoryType categoryType) {
        return categoryType == CategoryType.EXPENSE ? amount.negate() : amount;
    }

    private static TransactionResponse toResponse(Transaction transaction) {
        return toResponse(transaction, null);
    }

    private static TransactionResponse toResponse(Transaction transaction, in.srinithamizh.oxyvault.enums.DebitKind kind) {
        return new TransactionResponse(
                transaction.getId(),
                transaction.getDescription(),
                transaction.getAmount(),
                transaction.getSource().getId(),
                transaction.getPayment().getId(),
                transaction.getCategory().getId(),
                transaction.getCurrency(),
                transaction.getAdditionalInfo(),
                transaction.getCreatedAt(),
                transaction.getUpdatedAt(),
                transaction.getLoanId(),
                transaction.getLoanInterest(), kind
        );
    }
}
