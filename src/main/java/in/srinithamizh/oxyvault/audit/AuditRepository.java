package in.srinithamizh.oxyvault.audit;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.repository.Repository;

import java.util.UUID;

interface AuditRepository extends Repository<AuditEntry, UUID> {
    AuditEntry save(AuditEntry entry);
    Page<AuditEntry> findByOwnerId(UUID owner, Pageable page);
    Page<AuditEntry> findByOwnerIdAndArea(UUID owner, AuditEntry.Area area, Pageable page);
}
