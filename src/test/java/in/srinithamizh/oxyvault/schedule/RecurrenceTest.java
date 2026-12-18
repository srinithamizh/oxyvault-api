package in.srinithamizh.oxyvault.schedule;

import java.time.LocalDate;
import java.time.LocalTime;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class RecurrenceTest {
    private Schedule.Plan plan(Schedule.Frequency frequency, int every, int days) {
        return new Schedule.Plan("Example", Schedule.Action.EXPENSE, null, null, null, null, null, null,
                LocalDate.of(2027, 1, 31), null, LocalTime.NOON, "Asia/Kolkata", frequency, every, days);
    }

    @Test
    void monthlyRestoresOriginalDayAfterFebruary() {
        var p = plan(Schedule.Frequency.MONTHLY, 1, 0);
        var feb = p.after(p.startDate());
        assertEquals(LocalDate.of(2027, 2, 28), feb);
        assertEquals(LocalDate.of(2027, 3, 31), p.after(feb));
    }

    @Test
    void mondaysAndTuesdaysEveryOtherWeek() {
        var p = plan(Schedule.Frequency.WEEKLY, 2, 3);
        var monday = p.weekly(p.startDate());
        assertEquals(LocalDate.of(2027, 2, 8), monday);
        assertEquals(monday.plusDays(1), p.after(monday));
        assertEquals(monday.plusWeeks(2), p.after(p.after(monday)));
    }
}
