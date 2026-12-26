package in.srinithamizh.oxyvault.audit;

import in.srinithamizh.oxyvault.crypto.EncryptedText;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

import java.time.Instant;
import java.util.UUID;

@Entity
@Immutable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "audit_entries", indexes = {
        @Index(name = "audit_owner_time", columnList = "owner_id, occurred_at DESC, id DESC"),
        @Index(name = "audit_owner_area_time", columnList = "owner_id, area, occurred_at DESC, id DESC")
})
public class AuditEntry {
    public enum Area { SECURITY, FINANCE, SCHEDULES, SETTINGS }

    @Id @GeneratedValue private UUID id;
    @JsonIgnore @Column(nullable = false) private UUID ownerId;
    @JsonIgnore private UUID actorId;
    @Column(nullable = false, length = 24) private String actor;
    @Column(nullable = false) private Instant occurredAt;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20) private Area area;
    @Column(nullable = false, length = 100) private String action;
    private UUID targetId;
    @Convert(converter = EncryptedText.AuditEntryDetail.class)
    @Column(name = "detail", columnDefinition = "text")
    private String detail;

    AuditEntry(UUID owner, UUID actorId, String actor, Area area, String action, UUID target, String detail) {
        this.ownerId = owner;
        this.actorId = actorId;
        this.actor = actor;
        this.occurredAt = Instant.now();
        this.area = area;
        this.action = action;
        this.targetId = target;
        this.detail = detail == null ? null : detail.substring(0, Math.min(detail.length(), 512));
    }
}
