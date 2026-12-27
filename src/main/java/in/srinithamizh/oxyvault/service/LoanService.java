package in.srinithamizh.oxyvault.service;

import in.srinithamizh.oxyvault.audit.AuditLog;
import in.srinithamizh.oxyvault.audit.AuditEntry.Area;
import in.srinithamizh.oxyvault.dto.LoanRequest;
import in.srinithamizh.oxyvault.entity.*;
import in.srinithamizh.oxyvault.enums.LoanDirection;
import in.srinithamizh.oxyvault.enums.DebitKind;
import in.srinithamizh.oxyvault.enums.ContributionFrequency;
import in.srinithamizh.oxyvault.repository.LoanRepository;
import in.srinithamizh.oxyvault.schedule.LoanSchedules;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.springframework.http.HttpStatus.*;

@Service
@Transactional
@RequiredArgsConstructor
public class LoanService {
    private final AuditLog audit;
    private final FinanceChanges changes;
    private final LoanRepository loans;
    private final LoanSchedules schedules;
    private final TransactionService transactions;
    private final EntityManager entityManager;

    @Transactional(readOnly = true)
    public List<Loan> list(UUID userId, boolean investments) {
        var result = investments ? loans.findByUserIdAndDeletedAtIsNullAndKindIsNotNullOrderByStartDateDesc(userId)
                : loans.findByUserIdAndDeletedAtIsNullAndKindIsNullOrderByStartDateDesc(userId);
        result.forEach(Loan::loadHistory);
        return result;
    }

    public record DeleteConfirmation(@jakarta.validation.constraints.AssertTrue boolean confirmed,
            @jakarta.validation.constraints.NotNull java.util.Set<UUID> confirmedRuns) {}

    public void delete(UUID owner, UUID id, boolean investment, DeleteConfirmation confirmation) {
        changes.mark(owner);
        var loan = loans.findByIdAndUserId(id, owner).filter(l -> (l.getKind() != null) == investment)
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Plan not found."));
        schedules.stopConfirmed(loan, confirmation.confirmedRuns());
        // Preserve the ledger references and request IDs so retries cannot recreate the opening posting.
        loan.setDeletedAt(java.time.Instant.now());
        audit.record(owner, Area.FINANCE, investment ? "Deleted investment" : "Deleted loan", id, loan.getName());
    }

    public Loan create(UUID userId, LoanRequest request) {
        changes.mark(userId);
        // Serialize opening entries per owner so a retried submission cannot move money twice.
        entityManager.find(User.class, userId, LockModeType.PESSIMISTIC_WRITE);
        var movement = request.movement();
        var existing = loans.findByUserIdAndRequestId(userId, movement.requestId());
        if (existing.isPresent()) {
            if (existing.get().getDeletedAt() != null) throw new ResponseStatusException(CONFLICT, "Plan already deleted.");
            var requestedKind = request.kind() == DebitKind.DEBIT ? null : request.kind();
            if (existing.get().getKind() != requestedKind) throw new ResponseStatusException(CONFLICT, "Request already used.");
            existing.get().loadHistory();
            return existing.get();
        }
        validateDate(movement);
        Loan loan = new Loan();
        loan.setUserId(userId);
        loan.setRequestId(movement.requestId());
        loan.setProvider(request.provider().trim());
        loan.setName(request.name().trim());
        loan.setDirection(request.direction());
        loan.setPrincipal(request.principal());
        loan.setOutstanding(request.principal());
        loan.setStartDate(movement.date());
        if (request.kind() != null && request.kind() != DebitKind.DEBIT) {
            configureSavings(loan, request);
        } else if (request.months() != null) {
            if (request.firstDue() == null || !request.firstDue().isAfter(movement.date()) || request.annualRate() == null) {
                throw new ResponseStatusException(BAD_REQUEST, "Provide the rate and a first due date after disbursement.");
            }
            loan.setAnnualRate(request.annualRate());
            LoanSchedule.build(loan, request.months(), request.firstDue());
        } else if (request.firstDue() != null || request.annualRate() != null) {
            throw new ResponseStatusException(BAD_REQUEST, "A fixed schedule requires a term.");
        }
        configureImported(loan, request);
        if (request.importedContributions() != null) {
            int paid = request.importedContributions();
            loans.save(loan);
            if (paid < loan.getContributionCount()
                    && !loan.getFrequency().due(loan.getStartDate(), paid).isBefore(LocalDate.now(movement.timeZone()))) {
                var method = transactions.futurePaymentMethod(userId, movement);
                schedules.start(loan, movement.timeZone(), movement.sourceId(), method);
            }
            audit.record(userId, Area.FINANCE, "Imported investment", loan.getId(),
                    loan.getName() + " · INR " + loan.getPrincipal().toPlainString());
            return loan;
        }
        loans.save(loan);
        boolean borrowed = loan.getDirection() == LoanDirection.CREDIT;
        String label = loan.getKind() != null ? loan.getKind().label() + " contribution"
                : borrowed ? "Loan Received" : "Money Lent";
        var opening = transactions.postLoan(loan, movement, borrowed, label, loan.getPrincipal(), BigDecimal.ZERO);
        loan.setOpeningTransactionId(opening.getId());
        audit.record(userId, Area.FINANCE, loan.getKind() == null ? "Created loan" : "Created investment",
                loan.getId(), loan.getName() + " · INR " + loan.getPrincipal().toPlainString());
        schedules.synchronize(loan, movement.timeZone(), null);
        return loan;
    }

    private void configureImported(Loan loan, LoanRequest request) {
        loan.getImportedAmounts().clear();
        var amounts = request.importedAmounts();
        if (amounts != null) {
            if (loan.getKind() != DebitKind.CHIT || request.importedContributions() == null
                    || amounts.size() != request.importedContributions()
                    || amounts.stream().reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(request.principal()) != 0) {
                throw new ResponseStatusException(BAD_REQUEST, "Past installments must match the paid count and total.");
            }
            loan.getImportedAmounts().addAll(amounts);
            loan.setFirstContribution(amounts.getFirst());
        }
        if (request.importedContributions() != null) {
            int paid = request.importedContributions();
            var kind = loan.getKind();
            if ((kind != DebitKind.RD && kind != DebitKind.FD && kind != DebitKind.CHIT)
                    || paid > loan.getContributionCount()) {
                throw new ResponseStatusException(BAD_REQUEST, "Invalid number of prior contributions.");
            }
            // The RD input is one instalment. A variable scheme supplies the actual total.
            var invested = kind == DebitKind.RD ? request.principal().multiply(BigDecimal.valueOf(paid)) : request.principal();
            if (invested.precision() - invested.scale() > 17) {
                throw new ResponseStatusException(BAD_REQUEST, "Investment total is too large.");
            }
            loan.setImportedContributions(paid);
            loan.setPrincipal(invested);
            loan.setOutstanding(invested);
        }
    }

    public Loan editInvestment(UUID owner, UUID id, int expectedPayments, LoanRequest request) {
        changes.mark(owner);
        entityManager.find(User.class, owner, LockModeType.PESSIMISTIC_WRITE);
        var loan = loans.findByIdAndUserId(id, owner)
                .filter(l -> l.getKind() != null && l.getKind() != DebitKind.DEBIT)
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Investment not found."));
        loan.loadHistory();
        if (loan.getOutstanding().signum() <= 0 || loan.getPayments().size() != expectedPayments) {
            throw new ResponseStatusException(CONFLICT, "Investment payments changed. Refresh before editing.");
        }
        boolean imported = loan.getImportedContributions() != null;
        var start = request.movement().date();
        if (loan.getKind() != request.kind() || imported != (request.importedContributions() != null)) {
            throw new ResponseStatusException(BAD_REQUEST, "Investment type and origin cannot change.");
        }
        if (!imported && (!start.equals(loan.getStartDate()) || loan.getFirstContribution().compareTo(request.principal()) != 0)) {
            throw new ResponseStatusException(CONFLICT, "The opening transaction cannot be changed here.");
        }
        if (!loan.getPayments().isEmpty() && (!java.util.Objects.equals(loan.getImportedContributions(), request.importedContributions())
                || loan.getPayments().stream().anyMatch(payment -> payment.getPaidOn().isBefore(start))
                || (loan.getKind().fixedContribution() && loan.getFirstContribution().compareTo(request.principal()) != 0))) {
            throw new ResponseStatusException(CONFLICT, "Keep the recorded payment dates, numbering and fixed amount.");
        }
        validateDate(request.movement());
        var oldStart = loan.getStartDate();
        var oldFrequency = loan.getFrequency();
        var oldCount = loan.getContributionCount();
        var oldStep = loan.paymentStep();
        var oldMaturity = loan.getMaturityDate();
        loan.setName(request.name().trim());
        loan.setProvider(request.provider().trim());
        loan.setStartDate(start);
        configureSavings(loan, request);
        configureImported(loan, request);
        if (loan.paymentStep() + 1 > loan.getContributionCount()) {
            throw new ResponseStatusException(BAD_REQUEST, "The term cannot be shorter than the paid count.");
        }
        if (imported) {
            var posted = loan.getPayments().stream().map(LoanPayment::getPrincipal).reduce(BigDecimal.ZERO, BigDecimal::add);
            loan.setPrincipal(loan.getPrincipal().add(posted));
            loan.setOutstanding(loan.getPrincipal());
        }
        boolean reanchor = !oldStart.equals(start) || oldFrequency != loan.getFrequency() || oldStep != loan.paymentStep();
        schedules.editInvestment(loan, reanchor, !oldCount.equals(loan.getContributionCount())
                || !java.util.Objects.equals(oldMaturity, loan.getMaturityDate()));
        audit.record(owner, Area.FINANCE, "Edited investment", id, loan.getName());
        return loan;
    }

    public Loan payInvestment(UUID userId, UUID id, LoanRequest.Repayment request) {
        return pay(userId, id, request, true);
    }

    public Loan pay(UUID userId, UUID id, LoanRequest.Repayment request) {
        return pay(userId, id, request, false);
    }

    private Loan pay(UUID userId, UUID id, LoanRequest.Repayment request, boolean investmentOnly) {
        changes.mark(userId);
        entityManager.find(User.class, userId, LockModeType.PESSIMISTIC_WRITE);
        Loan loan = loans.findByIdAndUserId(id, userId)
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Loan not found"));
        if (investmentOnly && loan.getKind() == null) throw new ResponseStatusException(NOT_FOUND, "Investment not found.");
        loan.loadHistory();
        var movement = request.movement();
        if (loan.getPayments().stream().anyMatch(p -> movement.requestId().equals(p.getRequestId()))) return loan;
        if (loan.getOutstanding().signum() <= 0) throw new ResponseStatusException(CONFLICT, "Already settled.");
        validateDate(movement);
        if ((loan.getStartDate() != null && movement.date().isBefore(loan.getStartDate()))
                || loan.getPayments().stream().anyMatch(p -> movement.date().isBefore(p.getPaidOn()))) {
            throw new ResponseStatusException(BAD_REQUEST, "Payment predates the loan or a previous payment.");
        }
        boolean actualPayout = loan.getKind() != null && loan.getKind().actualReceipt() && Boolean.TRUE.equals(request.payout());
        if (actualPayout != (request.receivedAmount() != null) || (actualPayout && request.interest() != null)) {
            throw new ResponseStatusException(BAD_REQUEST, "Enter the actual amount received only for a Savings Scheme, MF or SIP payout.");
        }
        BigDecimal principal = request.principal();
        BigDecimal interest = request.interest() == null ? BigDecimal.ZERO : request.interest();
        if (loan.getKind() != null) {
            return recordSavings(loan, request, interest);
        }
        if (request.contributionNumber() != null || Boolean.TRUE.equals(request.payout())) {
            throw new ResponseStatusException(BAD_REQUEST, "This entry requires a repayment.");
        }
        if (!loan.getInstallments().isEmpty()) {
            LoanInstallment next = loan.getInstallments().stream().filter(i -> i.getPaidOn() == null)
                    .findFirst().orElseThrow(() -> new ResponseStatusException(CONFLICT, "Already paid."));
            if (!Integer.valueOf(next.getSequenceNumber()).equals(request.installmentNumber())) {
                throw new ResponseStatusException(CONFLICT, "Refresh and select the next unpaid instalment.");
            }
            principal = next.getPrincipal();
            interest = next.getInterest();
            next.setPaidOn(movement.date());
        } else if (request.installmentNumber() != null || principal == null || principal.compareTo(loan.getOutstanding()) > 0) {
            throw new ResponseStatusException(BAD_REQUEST, "Enter a principal payment within the outstanding balance.");
        }
        boolean received = loan.getDirection() == LoanDirection.DEBIT;
        var posted = transactions.postLoan(loan, movement, received, received ? "Money Recovered" : "Loan Repayment",
                principal.add(interest), interest);
        return finish(loan, request, posted, principal, interest);
    }

    private void configureSavings(Loan loan, LoanRequest request) {
        if (request.direction() != LoanDirection.DEBIT || request.months() != null
                || request.annualRate() != null || request.firstDue() != null) {
            throw new ResponseStatusException(BAD_REQUEST, "Choose a savings plan without EMI terms.");
        }
        loan.setKind(request.kind());
        loan.setExpectedInterest(request.expectedInterest() == null ? BigDecimal.ZERO : request.expectedInterest());
        loan.setFirstContribution(request.principal());
        if (request.kind() == DebitKind.MF || request.kind() == DebitKind.SIP) {
            if (request.maturityDate() != null || (request.expectedInterest() != null && request.expectedInterest().signum() != 0)) {
                throw new ResponseStatusException(BAD_REQUEST, "Record investment returns at redemption.");
            }
        }
        if (request.kind() == DebitKind.MF) {
            if (request.frequency() != null || request.contributionCount() != null) {
                throw new ResponseStatusException(BAD_REQUEST, "Choose SIP for recurring investments.");
            }
            loan.setContributionCount(1);
        } else if (request.kind() == DebitKind.FD) {
            if (request.maturityDate() == null || !request.maturityDate().isAfter(loan.getStartDate())) {
                throw new ResponseStatusException(BAD_REQUEST, "Maturity must follow the deposit date.");
            }
            loan.setContributionCount(1);
            loan.setMaturityDate(request.maturityDate());
        } else {
            var frequency = request.kind() == DebitKind.CHIT ? ContributionFrequency.MONTHLY : request.frequency();
            if (frequency == null || request.contributionCount() == null) {
                throw new ResponseStatusException(BAD_REQUEST, "Frequency and number of payments are required.");
            }
            loan.setFrequency(frequency);
            loan.setContributionCount(request.contributionCount());
            var maturity = frequency.due(loan.getStartDate(), loan.getContributionCount());
            if (maturity.getYear() > 9999) throw new ResponseStatusException(BAD_REQUEST, "Term is too long.");
            if (request.kind() != DebitKind.SIP) loan.setMaturityDate(maturity);
        }
    }

    private Loan recordSavings(Loan loan, LoanRequest.Repayment request, BigDecimal interest) {
        int paid = 1 + loan.paymentStep();
        boolean payout = Boolean.TRUE.equals(request.payout());
        if (request.installmentNumber() != null) throw new ResponseStatusException(BAD_REQUEST, "Unexpected EMI.");
        BigDecimal amount;
        if (payout) {
            if (paid != loan.getContributionCount() || request.contributionNumber() != null) {
                throw new ResponseStatusException(CONFLICT, "Complete all contributions before recording a payout.");
            }
            if (!loan.getKind().actualReceipt() && request.movement().date().isBefore(loan.getMaturityDate())) {
                throw new ResponseStatusException(CONFLICT, "Wait for the deposit to mature.");
            }
            amount = loan.getOutstanding();
            if (loan.getKind().actualReceipt()) {
                interest = request.receivedAmount().subtract(amount);
            }
        } else {
            if (paid >= loan.getContributionCount() || !Integer.valueOf(paid + 1).equals(request.contributionNumber())
                    || interest.signum() != 0) {
                throw new ResponseStatusException(CONFLICT, "Select the next unpaid contribution.");
            }
            amount = loan.getKind().fixedContribution() ? loan.getFirstContribution() : request.principal();
            if (amount == null || amount.precision() - amount.scale() > 14) {
                throw new ResponseStatusException(BAD_REQUEST, "Enter a valid contribution.");
            }
            loan.setPrincipal(loan.getPrincipal().add(amount));
        }
        String label = loan.getKind().label() + (payout ? " payout" : " contribution");
        var posted = transactions.postLoan(loan, request.movement(), payout, label, amount.add(interest), interest);
        return finish(loan, request, posted, amount, interest);
    }

    private Loan finish(Loan loan, LoanRequest.Repayment request, Transaction posted,
                        BigDecimal principal, BigDecimal interest) {
        var movement = request.movement();
        LoanPayment payment = new LoanPayment();
        payment.setRequestId(movement.requestId());
        payment.setTransactionId(posted.getId());
        payment.setPrincipal(principal);
        payment.setInterest(interest);
        payment.setPaidOn(movement.date());
        payment.setInstallmentNumber(request.installmentNumber());
        payment.setAccount(posted.getSource().getName());
        payment.setMethod(posted.getPayment().getName());
        loan.getPayments().add(payment);
        payment.setContributionNumber(request.contributionNumber());
        loan.setOutstanding(request.contributionNumber() == null
                ? loan.getOutstanding().subtract(principal) : loan.getOutstanding().add(principal));
        if (loan.getOutstanding().signum() == 0) loan.setSettledOn(movement.date());
        loans.flush();
        audit.record(loan.getUserId(), Area.FINANCE, loan.getKind() == null ? "Recorded loan payment"
                        : request.contributionNumber() != null ? "Recorded contribution" : "Recorded payout",
                loan.getId(), loan.getName() + " · INR " + posted.getAmount().toPlainString());
        if (movement.scheduledAt() == null) schedules.synchronize(loan, movement.timeZone(), posted);
        return loan;
    }

    private void validateDate(LoanRequest.Movement movement) {
        if (movement.date().isAfter(LocalDate.now(movement.timeZone()))) {
            throw new ResponseStatusException(BAD_REQUEST, "Use today's date or an earlier date.");
        }
    }
}
