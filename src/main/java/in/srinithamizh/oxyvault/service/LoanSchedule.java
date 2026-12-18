package in.srinithamizh.oxyvault.service;

import in.srinithamizh.oxyvault.entity.Loan;
import in.srinithamizh.oxyvault.entity.LoanInstallment;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;

import static java.math.MathContext.DECIMAL128;
import static java.math.RoundingMode.HALF_UP;

final class LoanSchedule {
    private LoanSchedule() {}

    static void build(Loan loan, int months, LocalDate firstDue) {
        BigDecimal balance = loan.getPrincipal();
        BigDecimal rate = loan.getAnnualRate().divide(BigDecimal.valueOf(1200), DECIMAL128);
        BigDecimal emi = rate.signum() == 0
                ? balance.divide(BigDecimal.valueOf(months), 2, HALF_UP)
                : balance.multiply(rate).divide(BigDecimal.ONE.subtract(
                        BigDecimal.ONE.add(rate).pow(-months, DECIMAL128)), 2, HALF_UP);
        loan.setEmi(emi);
        for (int i = 1; i <= months; i++) {
            BigDecimal interest = balance.multiply(rate).setScale(2, HALF_UP);
            BigDecimal principal = i == months ? balance : emi.subtract(interest);
            if (principal.signum() <= 0 || (i < months && principal.compareTo(balance) >= 0)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a shorter term for this amount and rate.");
            }
            LoanInstallment installment = new LoanInstallment();
            installment.setSequenceNumber(i);
            installment.setDueDate(firstDue.plusMonths(i - 1));
            installment.setPrincipal(principal);
            installment.setInterest(interest);
            loan.getInstallments().add(installment);
            balance = balance.subtract(principal);
        }
    }
}
