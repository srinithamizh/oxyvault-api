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
import in.srinithamizh.oxyvault.repository.CategoryRepository;
import in.srinithamizh.oxyvault.repository.PaymentMethodRepository;
import in.srinithamizh.oxyvault.repository.SourceRepository;
import in.srinithamizh.oxyvault.repository.TransactionRepository;
import in.srinithamizh.oxyvault.repository.UserRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import in.srinithamizh.oxyvault.dto.TransactionPage;
import in.srinithamizh.oxyvault.dto.StatementPage;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import in.srinithamizh.oxyvault.dto.TransactionPage.DailyTotals;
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

    private final ReportLedger ledger;

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public StatementPage statement(UUID userId, UUID sourceId, UUID paymentId, UUID categoryId,
                                   CategoryType type, Instant from, Instant to, int page) {
        final int size = 500;
        if (page < 0 || page > Integer.MAX_VALUE / size || (from != null && to != null && from.isAfter(to))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid statement range.");
        }
        var revision = entityManager.createQuery("select u.financeRevision from User u where u.id = :owner", Long.class)
                .setParameter("owner", userId).getSingleResult();
        var filter = ledger.new Filter(userId,sourceId,paymentId,categoryId,type,from,to);
        var results = filter.page((long)page * size,size + 1,true);
        var rows = ledger.details(userId,results.stream().limit(size).toList()).stream()
                .map(ReportLedger.Entry::statement).toList();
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
        var filter = ledger.new Filter(userId,sourceId,paymentId,categoryId,type,from,to);
        var totals = filter.totals(null,zone);
        long offset = (long) page * size;
        var keys = filter.page(offset,size,false);
        var entries = ledger.details(userId,keys);
        var kinds = loans.kindsFor(userId, entries.stream().map(ReportLedger.Entry::tx)
                .filter(java.util.Objects::nonNull).map(Transaction::getLoanId)
                .filter(java.util.Objects::nonNull).distinct().toList());
        var result = entries.stream().map(entry -> entry.key().transfer() ? entry.movement()
                : toResponse(entry.tx(),entry.tx().getLoanId()==null ? null : kinds.get(entry.tx().getLoanId()))).toList();
        var metadata = new TransactionPage.Metadata(size,page,totals.count(),(int)Math.ceil((double)totals.count()/size));
        var daily = new HashMap<String,DailyTotals>();
        for (var key : keys) {
            var day = key.date().atZone(zone).toLocalDate().toString();
            var current = daily.getOrDefault(day,new DailyTotals(BigDecimal.ZERO,BigDecimal.ZERO));
            daily.put(day,switch (key.kind()) {
                case "INCOME" -> new DailyTotals(current.income().add(key.amount()),current.expense());
                case "EXPENSE" -> new DailyTotals(current.income(),current.expense().add(key.amount()));
                default -> current;
            });
        }
        if (!keys.isEmpty()) {
            var edges = new java.util.HashSet<LocalDate>();
            if (page>0) edges.add(keys.getFirst().date().atZone(zone).toLocalDate());
            if (offset+size<totals.count()) edges.add(keys.getLast().date().atZone(zone).toLocalDate());
            for (var day : edges) {
                var sum = filter.totals(day,zone);
                daily.put(day.toString(),new DailyTotals(sum.income(),sum.expense()));
            }
        }
        return new TransactionPage(result,metadata,totals.income(),totals.expense(),totals.first(),totals.last(),daily);
    }

    @Transactional
    public TransactionResponse createTransaction(UUID userId, TransactionRequest request) {
        return createTransaction(userId, request, postingDate(request), null);
    }

    @Transactional
    public TransactionResponse createTransaction(UUID userId, TransactionRequest request, Instant scheduledAt,
                                                 CategoryType expectedType) {
        changes.mark(userId);
        return createForLockedOwner(userId, request, scheduledAt, expectedType);
    }

    TransactionResponse createForLockedOwner(UUID userId, TransactionRequest request, Instant scheduledAt,
                                              CategoryType expectedType) {
        User user = userRepository.getReferenceById(userId);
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
        Instant date = postingDate(request);
        Category category = findOwnedCategory(request.categoryId(), userId);
        if (transaction.getPlanItem() != null &&
                (transaction.getAmount().compareTo(request.amount()) != 0 ||
                        category.getType() != transaction.getCategory().getType())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Delete this payment to reopen the amount in Expense Plans before changing its amount or type.");
        }
        String before = auditSummary(transaction);
        Source oldSource = transaction.getSource();
        Category oldCategory = transaction.getCategory();
        Map<UUID, Source> sources = lockOwnedSources(userId, List.of(oldSource.getId(), request.sourceId()));
        Source newSource = sources.get(request.sourceId());
        PaymentMethod payment = resolvePayment(newSource, request.paymentId(), userId);

        BigDecimal oldBalanceEffect = transactionBalanceEffect(transaction.getAmount(), oldCategory.getType());
        BigDecimal newBalanceEffect = transactionBalanceEffect(request.amount(), category.getType());
        if (oldSource.getId().equals(newSource.getId())) {
            applyBalanceChange(newSource, newBalanceEffect.subtract(oldBalanceEffect));
        } else {
            applyBalanceChange(oldSource, oldBalanceEffect.negate());
            applyBalanceChange(newSource, newBalanceEffect);
        }

        if (date != null) transaction.setCreatedAt(date);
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
        // Run @PreUpdate before serializing updatedAt.
        entityManager.flush();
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

    private Source loanSource(UUID owner, LoanRequest.Movement movement) {
        if (movement.sourceId() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose an account.");
        Source source = lockOwnedSources(owner, List.of(movement.sourceId())).get(movement.sourceId());
        if (source.getType() != SourceType.CASH && source.getType() != SourceType.BANK) {
            throw new in.srinithamizh.oxyvault.exception.TransactionReferenceConflictException(
                    "Choose a cash or bank account.");
        }
        return source;
    }

    UUID futurePaymentMethod(UUID owner, LoanRequest.Movement movement) {
        return resolvePayment(loanSource(owner, movement), movement.paymentId(), owner).getId();
    }

    Transaction postLoan(Loan loan, LoanRequest.Movement movement, boolean income, String label,
                         BigDecimal amount, BigDecimal interest) {
        UUID owner = loan.getUserId();
        User user = userRepository.getReferenceById(owner);
        Source source = loanSource(owner, movement);
        PaymentMethod method = resolvePayment(source, movement.paymentId(), owner);
        CategoryType type = income ? CategoryType.INCOME : CategoryType.EXPENSE;
        Category category = categoryRepository.findFirstByUserIdAndTypeAndNameIgnoreCase(owner, type, label)
                .orElseGet(() -> categoryRepository.save(Category.builder().user(user).name(CategoryService.capitalizeWords(label)).type(type).build()));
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

    private static Instant postingDate(TransactionRequest request) {
        Instant date = request.createdAt();
        if (date != null && date.isBefore(Instant.parse("1900-01-01T00:00:00Z"))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Transaction date is out of range.");
        }
        return date;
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
                transaction.getLoanInterest(), kind, null
        );
    }
}
