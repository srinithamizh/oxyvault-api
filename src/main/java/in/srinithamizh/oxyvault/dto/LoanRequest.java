package in.srinithamizh.oxyvault.dto;

import in.srinithamizh.oxyvault.enums.LoanDirection;
import in.srinithamizh.oxyvault.enums.DebitKind;
import in.srinithamizh.oxyvault.enums.ContributionFrequency;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import java.util.UUID;

public record LoanRequest(
        @NotNull LoanDirection direction,
        @NotBlank @Size(max = 100) String name,
        @NotBlank @Size(max = 100) String provider,
        @NotNull @DecimalMin("0.01") @Digits(integer = 14, fraction = 2) BigDecimal principal,
        @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 4) BigDecimal annualRate,
        @Min(1) @Max(600) Integer months,
        LocalDate firstDue,
        DebitKind kind,
        ContributionFrequency frequency,
        @Min(1) @Max(10000) Integer contributionCount,
        @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal expectedInterest,
        LocalDate maturityDate,
        @Min(1) @Max(10000) Integer importedContributions,
        @Size(min=1, max=10000) List<@NotNull @Positive @Digits(integer=14, fraction=2) BigDecimal> importedAmounts,
        @NotNull @Valid Movement movement
) {
    public record Movement(
            @NotNull UUID requestId,
            UUID sourceId,
            UUID paymentId,
            @NotNull LocalDate date,
            @NotNull ZoneId timeZone,
            @Size(max = 2000) String notes,
            @com.fasterxml.jackson.annotation.JsonIgnore Instant scheduledAt
    ) {}

    public record Repayment(
            @NotNull @Valid Movement movement,
            @Positive Integer installmentNumber,
            @Positive Integer contributionNumber,
            Boolean payout,
            @DecimalMin("0.01") @Digits(integer = 17, fraction = 2) BigDecimal receivedAmount,
            @DecimalMin("0.01") @Digits(integer = 17, fraction = 2) BigDecimal principal,
            @DecimalMin("0") @Digits(integer = 14, fraction = 2) BigDecimal interest
    ) {}
}
