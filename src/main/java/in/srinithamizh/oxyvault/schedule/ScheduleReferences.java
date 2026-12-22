package in.srinithamizh.oxyvault.schedule;

import in.srinithamizh.oxyvault.exception.TransactionReferenceConflictException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Settings writes and schedule changes both hold the owner's finance lock. */
@Component
@RequiredArgsConstructor
public class ScheduleReferences {
    private final ScheduleRepository schedules;

    public void checkSource(UUID owner, UUID source) {
        if (schedules.existsByOwnerIdAndActiveTrueAndPlanSourceId(owner, source)) {
            throw conflict("source");
        }
    }

    public void checkCategory(UUID owner, UUID category) {
        if (schedules.existsByOwnerIdAndActiveTrueAndPlanCategoryId(owner, category)) {
            throw conflict("category");
        }
    }

    public void checkPayment(UUID owner, UUID payment) {
        if (schedules.existsByOwnerIdAndActiveTrueAndPlanPaymentId(owner, payment)) {
            throw conflict("payment method");
        }
    }

    private static TransactionReferenceConflictException conflict(String field) {
        return new TransactionReferenceConflictException(
                "An active schedule uses this " + field + ". Edit or stop the schedule first.");
    }
}
