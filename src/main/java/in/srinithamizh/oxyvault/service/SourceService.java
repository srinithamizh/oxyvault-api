package in.srinithamizh.oxyvault.service;

import in.srinithamizh.oxyvault.audit.AuditLog;
import in.srinithamizh.oxyvault.audit.AuditEntry.Area;
import in.srinithamizh.oxyvault.dto.SourceRequest;
import in.srinithamizh.oxyvault.dto.SourceResponse;
import in.srinithamizh.oxyvault.entity.Source;
import in.srinithamizh.oxyvault.entity.User;
import in.srinithamizh.oxyvault.exception.SourceNotFoundException;
import in.srinithamizh.oxyvault.exception.TransactionReferenceConflictException;
import in.srinithamizh.oxyvault.exception.UserNotFoundException;
import in.srinithamizh.oxyvault.repository.SourceRepository;
import in.srinithamizh.oxyvault.repository.TransactionRepository;
import in.srinithamizh.oxyvault.repository.UserRepository;
import in.srinithamizh.oxyvault.schedule.ScheduleReferences;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;
import in.srinithamizh.oxyvault.enums.LoanDirection;
import in.srinithamizh.oxyvault.enums.SourceType;


@Service
@RequiredArgsConstructor
@Slf4j
public class SourceService {
    private final AuditLog audit;
    private final FinanceChanges changes;
    private final ScheduleReferences schedules;

    private final SourceRepository sourceRepository;
    private final TransactionRepository transactionRepository;
    private final UserRepository userRepository;

    @Transactional(readOnly = true)
    public List<SourceResponse> getSources(UUID userId, boolean includeArchived) {
        return sourceRepository.findAllByUserId(userId).stream()
                .filter(source -> includeArchived || source.getType() != SourceType.LOAN)
                .sorted(java.util.Comparator.comparing(Source::getName))
                .map(SourceService::toResponse)
                .toList();
    }

    @Transactional
    public SourceResponse createSource(UUID userId, SourceRequest request) {
        changes.mark(userId);
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new UserNotFoundException("User not found"));
        Source source = toSource(request, user);
        Source savedSource = sourceRepository.save(source);
        audit.record(userId, Area.SETTINGS, "Created source", savedSource.getId(),
                savedSource.getName());
        log.info("Created source id={} type={} for user id={}", savedSource.getId(), savedSource.getType(), userId);
        return toResponse(savedSource);
    }

    @Transactional
    public SourceResponse updateSource(UUID userId, UUID sourceId, SourceRequest request) {
        changes.mark(userId);
        Source source = findOwnedSource(userId, sourceId);
        source.requireActive();
        if (source.getType() != request.type()) schedules.checkSource(userId, sourceId);
        var oldBalance = source.getBalance();
        String oldName = source.getName();
        applyRequest(source, request);
        String detail = oldName.equals(source.getName()) ? oldName : oldName + " → " + source.getName();
        if (oldBalance.compareTo(source.getBalance()) != 0) {
            detail += " · Balance " + oldBalance.toPlainString() + " → " + source.getBalance().toPlainString();
        }
        audit.record(userId, Area.SETTINGS, "Updated source", source.getId(), detail);
        log.info("Updated source id={} type={} for user id={}", sourceId, source.getType(), userId);
        return toResponse(source);
    }

    @Transactional
    public void deleteSource(UUID userId, UUID sourceId) {
        changes.mark(userId);
        Source source = findOwnedSource(userId, sourceId);
        source.requireActive();
        schedules.checkSource(userId, sourceId);
        if (transactionRepository.existsBySourceId(sourceId)) {
            throw new TransactionReferenceConflictException(
                    "You can't delete this source because it is recorded in a transaction. "
                            + "Update the transaction and then delete this source."
            );
        }
        sourceRepository.delete(source);
        audit.record(userId, Area.SETTINGS, "Deleted source", source.getId(),
                source.getName());
        log.info("Deleted source id={} for user id={}", sourceId, userId);
    }

    private Source findOwnedSource(UUID userId, UUID sourceId) {
        return sourceRepository.findByIdAndUserIdForUpdate(sourceId, userId)
                .orElseThrow(() -> new SourceNotFoundException("Source not found"));
    }

    private static Source toSource(SourceRequest request, User user) {
        Source source = Source.builder()
                .user(user)
                .build();
        applyRequest(source, request);
        return source;
    }

    private static void applyRequest(Source source, SourceRequest request) {
        if (request.type() == SourceType.LOAN) {
            throw new TransactionReferenceConflictException("Create loans in Credits / Debits.");
        }
        source.setType(request.type());
        source.setName(request.name().trim());
        source.setAccountType(request.accountType());
        source.setLastFour(request.lastFour());
        source.setBalance(request.balance());
        source.setCreditLimit(request.creditLimit());
        source.setProvider(request.provider() == null ? null : request.provider().trim());
        source.setEmi(request.emi());
        source.setInterestRate(request.interestRate());
    }

    private static SourceResponse toResponse(Source source) {
        return new SourceResponse(
                source.getId(),
                source.getType(),
                source.getName(),
                source.getUser().getId(),
                source.getAccountType(),
                source.getLastFour(),
                source.getBalance(),
                source.getCreditLimit(),
                source.getProvider(),
                source.getEmi(),
                source.getInterestRate(),
                source.getType() == SourceType.LOAN && source.getDirection() == null
                        ? LoanDirection.CREDIT : source.getDirection(),
                source.getSettledAt()
        );
    }
}
