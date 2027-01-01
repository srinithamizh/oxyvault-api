package in.srinithamizh.oxyvault.schedule;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import in.srinithamizh.oxyvault.crypto.EncryptedText;
import jakarta.validation.constraints.*;
import lombok.Getter;
import java.math.BigDecimal;
import java.time.*;
import java.util.UUID;

@Entity
@Getter
@Table(name = "posting_schedule", indexes = {
    @Index(columnList = "active,next_run"), @Index(columnList = "owner_id,active")
})
public class Schedule {
    public enum Action { INCOME, EXPENSE, REPAYMENT, CONTRIBUTION, PAYOUT }
    public enum Frequency { ONCE, DAILY, WEEKLY, MONTHLY, YEARLY }

    @Embeddable
    public record Plan(
        @Convert(converter = EncryptedText.ScheduleName.class)
        @Column(columnDefinition = "text")
        @NotBlank @Size(max=100) String name,
        @NotNull @Enumerated(EnumType.STRING) Action action,
        @NotNull UUID sourceId, UUID paymentId, UUID categoryId, UUID loanId,
        @Positive @Digits(integer=14, fraction=2) @Column(precision=16, scale=2) BigDecimal amount,
        @PositiveOrZero @Digits(integer=14, fraction=2) @Column(precision=16, scale=2) BigDecimal interest,
        @NotNull LocalDate startDate, LocalDate endDate, @NotNull LocalTime localTime,
        @NotBlank @Size(max=80) String timeZone,
        @NotNull @Enumerated(EnumType.STRING) Frequency frequency,
        @Min(1) @Max(365) int everyN, @Min(0) @Max(127) int weekdays
    ) {
        // Monday is bit zero. Anchor month ends to the original day after a short month.
        LocalDate weekly(LocalDate date) {
            var anchor = startDate.minusDays(startDate.getDayOfWeek().getValue()-1);
            while (true) {
                long week = (date.toEpochDay()-anchor.toEpochDay()) / 7;
                if (week % everyN != 0) date = anchor.plusWeeks(week + everyN - week % everyN);
                if ((weekdays & (1 << (date.getDayOfWeek().getValue()-1))) != 0) return date;
                date = date.plusDays(1);
            }
        }

        LocalDate after(LocalDate date) {
            return switch (frequency) {
                case ONCE -> null;
                case DAILY -> date.plusDays(everyN);
                case WEEKLY -> weekly(date.plusDays(1));
                case MONTHLY, YEARLY -> {
                    var month = YearMonth.from(date).plusMonths(frequency == Frequency.YEARLY ? 12L*everyN : everyN);
                    yield month.atDay(Math.min(month.lengthOfMonth(), startDate.getDayOfMonth()));
                }
            };
        }
    }

    @Id @GeneratedValue UUID id;
    @JsonIgnore UUID ownerId;
    @Embedded Plan plan;
    UUID runId;
    Instant nextRun;
    LocalDate dueDate;
    boolean active;
    String failure;
    int expectedStep;
    Boolean automatic;
    @Transient in.srinithamizh.oxyvault.enums.DebitKind investmentKind;

    void queue(LocalDate date) {
        failure = null;
        active = date != null && (plan.endDate == null || !date.isAfter(plan.endDate));
        if (active) {
            dueDate = date;
            nextRun = date.atTime(plan.localTime).atZone(ZoneId.of(plan.timeZone)).toInstant();
            runId = UUID.randomUUID();
        }
    }
}
