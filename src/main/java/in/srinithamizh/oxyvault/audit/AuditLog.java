package in.srinithamizh.oxyvault.audit;

import in.srinithamizh.oxyvault.security.UserPrincipal;
import in.srinithamizh.oxyvault.service.AccountChanged;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static in.srinithamizh.oxyvault.audit.AuditEntry.Area.SECURITY;

@Service
@RequiredArgsConstructor
public class AuditLog {
    private final AuditRepository entries;
    private final JdbcTemplate jdbc;
    private final ApplicationEventPublisher events;

    // Each business event commits or rolls back together with its originating change.
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(UUID owner, AuditEntry.Area area, String action, UUID target, String detail) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        UUID actor = auth != null && auth.getPrincipal() instanceof UserPrincipal user ? user.getId() : null;
        String label = actor == null ? "Scheduler" : owner.equals(actor) ? "You" : "Administrator";
        entries.save(new AuditEntry(owner, actor, label, area, action, target, detail));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void registered(UUID owner) {
        entries.save(new AuditEntry(owner, owner, "You", SECURITY, "Account registered", null, null));
    }

    // Authentication has no financial or settings write to signal other connected devices.
    @Transactional
    public void signIn(UUID owner, boolean success) {
        jdbc.update("update users set account_revision = account_revision + 1 where id = ?", owner);
        entries.save(new AuditEntry(owner, success ? owner : null, success ? "You" : "Unknown",
                SECURITY, success ? "Signed in" : "Failed sign-in attempt", null, null));
        events.publishEvent(new AccountChanged(owner));
    }
}
