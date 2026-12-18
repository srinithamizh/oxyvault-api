package in.srinithamizh.oxyvault.schedule;

import in.srinithamizh.oxyvault.entity.User;
import in.srinithamizh.oxyvault.repository.LoanRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.time.ZoneId;

@Component
@RequiredArgsConstructor
class ExistingLoanSchedules implements ApplicationRunner {
    private final LoanRepository loans;
    private final LoanSchedules schedules;
    private final EntityManager em;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        // Older loans stored only calendar dates. Use the app's INR reporting region.
        for (var loan : loans.withoutPaymentSchedule()) {
            em.find(User.class, loan.getUserId(), LockModeType.PESSIMISTIC_WRITE);
            schedules.synchronize(loan, ZoneId.of("Asia/Kolkata"), null);
        }
    }
}
