package in.srinithamizh.oxyvault.schedule;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import in.srinithamizh.oxyvault.crypto.EncryptedText;
import lombok.Getter;
import java.time.Instant;
import java.util.UUID;

@Entity
@Getter
@Table(indexes = @Index(columnList="owner_id,recorded"))
class PostingEvent {
    @Id @GeneratedValue UUID id;
    @JsonIgnore UUID ownerId;
    UUID scheduleId;
    UUID runId;
    @Convert(converter = EncryptedText.EventName.class)
    @Column(columnDefinition = "text")
    String name;
    Instant due;
    Instant recorded;
    String outcome;
    String reason;
    UUID transactionId;

    protected PostingEvent() {}

    PostingEvent(Schedule s, String outcome, UUID transactionId) {
        ownerId = s.ownerId;
        scheduleId = s.id;
        runId = s.runId;
        name = s.plan.name();
        due = s.nextRun;
        recorded = Instant.now();
        reason = s.failure;
        this.outcome = outcome;
        this.transactionId = transactionId;
    }
}
