package in.srinithamizh.oxyvault.enums;

import java.time.LocalDate;

public enum ContributionFrequency {
    DAILY, WEEKLY, MONTHLY, YEARLY;

    public LocalDate due(LocalDate start, int periods) {
        return switch (this) {
            case DAILY -> start.plusDays(periods);
            case WEEKLY -> start.plusWeeks(periods);
            case MONTHLY -> start.plusMonths(periods);
            case YEARLY -> start.plusYears(periods);
        };
    }
}
