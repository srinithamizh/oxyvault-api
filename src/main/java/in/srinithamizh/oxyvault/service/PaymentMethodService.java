package in.srinithamizh.oxyvault.service;

import in.srinithamizh.oxyvault.audit.AuditLog;
import in.srinithamizh.oxyvault.audit.AuditEntry.Area;
import in.srinithamizh.oxyvault.dto.PaymentMethodRequest;
import in.srinithamizh.oxyvault.dto.PaymentMethodResponse;
import in.srinithamizh.oxyvault.entity.PaymentMethod;
import in.srinithamizh.oxyvault.entity.User;
import in.srinithamizh.oxyvault.exception.PaymentMethodNotFoundException;
import in.srinithamizh.oxyvault.exception.TransactionReferenceConflictException;
import in.srinithamizh.oxyvault.exception.UserNotFoundException;
import in.srinithamizh.oxyvault.repository.PaymentMethodRepository;
import in.srinithamizh.oxyvault.repository.TransactionRepository;
import in.srinithamizh.oxyvault.repository.UserRepository;
import in.srinithamizh.oxyvault.schedule.ScheduleReferences;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class PaymentMethodService {
    private final AuditLog audit;
    private final FinanceChanges changes;
    private final ScheduleReferences schedules;

    private final PaymentMethodRepository paymentMethodRepository;
    private final TransactionRepository transactionRepository;
    private final UserRepository userRepository;

    @Transactional(readOnly = true)
    public List<PaymentMethodResponse> getPaymentMethods(UUID userId) {
        return paymentMethodRepository.findAllByUserIdOrderByNameAsc(userId).stream()
                .map(PaymentMethodService::toResponse)
                .toList();
    }

    @Transactional
    public PaymentMethodResponse createPaymentMethod(UUID userId, PaymentMethodRequest request) {
        changes.mark(userId);
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new UserNotFoundException("User not found"));
        PaymentMethod paymentMethod = PaymentMethod.builder()
                .name(request.name().trim())
                .user(user)
                .build();
        PaymentMethod savedPaymentMethod = paymentMethodRepository.save(paymentMethod);
        audit.record(userId, Area.SETTINGS, "Created payment method", savedPaymentMethod.getId(),
                savedPaymentMethod.getName());
        log.info("Created payment method id={} for user id={}", savedPaymentMethod.getId(), userId);
        return toResponse(savedPaymentMethod);
    }

    @Transactional
    public PaymentMethodResponse updatePaymentMethod(
            UUID userId,
            UUID paymentMethodId,
            PaymentMethodRequest request
    ) {
        changes.mark(userId);
        PaymentMethod paymentMethod = findOwnedPaymentMethod(userId, paymentMethodId);
        if ("Cash".equalsIgnoreCase(paymentMethod.getName()) && !"Cash".equalsIgnoreCase(request.name().trim())) {
            schedules.checkPayment(userId, paymentMethodId);
        }
        paymentMethod.setName(request.name().trim());
        audit.record(userId, Area.SETTINGS, "Updated payment method", paymentMethod.getId(),
                paymentMethod.getName());
        log.info("Updated payment method id={} for user id={}", paymentMethodId, userId);
        return toResponse(paymentMethod);
    }

    @Transactional
    public void deletePaymentMethod(UUID userId, UUID paymentMethodId) {
        changes.mark(userId);
        PaymentMethod paymentMethod = findOwnedPaymentMethod(userId, paymentMethodId);
        schedules.checkPayment(userId, paymentMethodId);
        if (transactionRepository.existsByPaymentId(paymentMethodId)) {
            throw new TransactionReferenceConflictException(
                    "You can't delete this payment method because it is recorded in a transaction. "
                            + "Update the transaction and then delete this payment method."
            );
        }
        paymentMethodRepository.delete(paymentMethod);
        audit.record(userId, Area.SETTINGS, "Deleted payment method", paymentMethod.getId(),
                paymentMethod.getName());
        log.info("Deleted payment method id={} for user id={}", paymentMethodId, userId);
    }

    private PaymentMethod findOwnedPaymentMethod(UUID userId, UUID paymentMethodId) {
        return paymentMethodRepository.findByIdAndUserId(paymentMethodId, userId)
                .orElseThrow(() -> new PaymentMethodNotFoundException("Payment method not found"));
    }

    private static PaymentMethodResponse toResponse(PaymentMethod paymentMethod) {
        return new PaymentMethodResponse(paymentMethod.getId(), paymentMethod.getName());
    }
}
