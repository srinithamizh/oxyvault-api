package in.srinithamizh.oxyvault.service;

import in.srinithamizh.oxyvault.entity.Loan;
import in.srinithamizh.oxyvault.enums.LoanDirection;
import in.srinithamizh.oxyvault.enums.SourceType;
import in.srinithamizh.oxyvault.repository.LoanRepository;
import in.srinithamizh.oxyvault.repository.SourceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.ZoneOffset;

@Component
@RequiredArgsConstructor
public class LegacyLoanImport implements ApplicationRunner {
    private final SourceRepository sources;
    private final LoanRepository loans;

    // Preserve original source keys for historical reports. Never replay an opening cash flow.
    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        for (var old : sources.findByType(SourceType.LOAN)) {
            if (loans.existsByLegacySourceId(old.getId())) continue;
            Loan loan = new Loan();
            loan.setLegacySourceId(old.getId());
            loan.setUserId(old.getUser().getId());
            loan.setName(old.getName());
            loan.setProvider(old.getProvider());
            loan.setDirection(old.getDirection() == null ? LoanDirection.CREDIT : old.getDirection());
            loan.setPrincipal(old.getBalance());
            loan.setAnnualRate(old.getInterestRate());
            loan.setEmi(old.getEmi());
            loan.setOutstanding(old.getSettledAt() == null ? old.getBalance() : BigDecimal.ZERO);
            if (old.getSettledAt() != null) loan.setSettledOn(old.getSettledAt().atZone(ZoneOffset.UTC).toLocalDate());
            loans.save(loan);
        }
    }
}
