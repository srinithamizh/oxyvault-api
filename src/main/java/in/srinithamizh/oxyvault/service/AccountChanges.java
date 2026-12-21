package in.srinithamizh.oxyvault.service;

import in.srinithamizh.oxyvault.audit.AuditLog;
import in.srinithamizh.oxyvault.audit.AuditEntry.Area;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AccountChanges {
    private final AuditLog audit;
    private final JdbcTemplate jdbc;
    private final org.springframework.context.ApplicationEventPublisher events;

    @Transactional(propagation = Propagation.MANDATORY)
    public void directoryChanged(UUID affected) {
        jdbc.update("""
                update users set account_revision = account_revision + 1
                where role = 'ADMIN' or id = ?
                """, affected);
        events.publishEvent(new AccountChanged(null));
    }

    public void sessionRevoked(String username) {
        UUID owner = jdbc.queryForObject("select id from users where username = ?", UUID.class, username);
        audit.record(owner, Area.SECURITY, "Signed out of all devices", null, null);
        events.publishEvent(new AccountChanged(owner));
    }

    public record Appearance(
            @Pattern(regexp = "light|dark|system") String mode,
            @Pattern(regexp = "green|blue|violet|orange|rose") String accent) {}

    public Appearance appearance(UUID owner) {
        return jdbc.queryForObject("select theme_mode, accent from users where id = ?",
                (rs, row) -> new Appearance(rs.getString(1), rs.getString(2)), owner);
    }

    @Transactional
    public Appearance updateAppearance(UUID owner, Appearance patch) {
        // Concurrent changes to different preferences must preserve each other.
        jdbc.update("""
                update users set theme_mode = coalesce(?, theme_mode), accent = coalesce(?, accent),
                account_revision = account_revision + 1 where id = ?
                """, patch.mode(), patch.accent(), owner);
        events.publishEvent(new AccountChanged(owner));
        var current = appearance(owner);
        audit.record(owner, Area.SETTINGS, "Updated appearance", null,
                java.util.stream.Stream.of(current.mode(), current.accent()).filter(java.util.Objects::nonNull)
                        .collect(java.util.stream.Collectors.joining(" · ")));
        return current;
    }
}
