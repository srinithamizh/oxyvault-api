package in.srinithamizh.oxyvault.schedule;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.ArrayList;

import static java.math.BigDecimal.ZERO;

/** List this seven-day window separately from month-end spending commitments. */
final class PaymentWindow {
    enum Kind { PLAN, EMI, INVESTMENT, REPAYMENT, EXPENSE }
    record Payment(LocalDate date, String name, Kind kind, BigDecimal amount) {}
    record Forecast(List<Payment> upcoming, int weekCount, BigDecimal weekTotal, int weekUnpriced, int overdue) {}

    private static final Comparator<Payment> ORDER = Comparator.comparing(Payment::date)
            .thenComparing(Payment::name).thenComparing(Payment::kind)
            .thenComparing(Payment::amount, Comparator.nullsLast(Comparator.naturalOrder()));
    private final List<Payment> next = new ArrayList<>();
    private final LocalDate today;
    private final LocalDate monthEnd;
    private final LocalDate weekEnd;
    private int weekUnpriced, overdue;
    private BigDecimal weekTotal = ZERO;
    BigDecimal plans = ZERO, installments = ZERO, scheduled = ZERO;
    int unpriced;

    PaymentWindow(LocalDate today) {
        this.today = today;
        monthEnd = today.withDayOfMonth(today.lengthOfMonth());
        weekEnd = today.plusDays(6);
    }

    boolean needed(LocalDate day) {
        return !day.isAfter(monthEnd) || !day.isAfter(weekEnd);
    }

    void add(LocalDate day, String name, Kind kind, BigDecimal amount) {
        if (day == null || !day.isAfter(monthEnd)) {
            if (amount == null) unpriced++;
            else switch (kind) {
                case PLAN -> plans = plans.add(amount);
                case EMI -> installments = installments.add(amount);
                default -> scheduled = scheduled.add(amount);
            }
        }
        if (day == null) return;
        if (day.isBefore(today)) overdue++;
        else if (!day.isAfter(weekEnd)) {
            next.add(new Payment(day, name, kind, amount));
            if (amount == null) weekUnpriced++;
            else weekTotal = weekTotal.add(amount);
        }
    }

    Forecast forecast() {
        return new Forecast(next.stream().sorted(ORDER).toList(), next.size(), weekTotal, weekUnpriced, overdue);
    }
}
