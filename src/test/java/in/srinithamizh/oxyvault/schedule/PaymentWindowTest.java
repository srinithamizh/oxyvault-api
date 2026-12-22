package in.srinithamizh.oxyvault.schedule;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static in.srinithamizh.oxyvault.schedule.PaymentWindow.Kind.*;

class PaymentWindowTest {
    @Test
    void sevenDayForecastCrossesMonthEndAndCountsBeyondFiveDisplayedPayments() {
        var today = LocalDate.of(2028,2,29);
        var window = new PaymentWindow(today);
        window.add(null,"Undated",PLAN,BigDecimal.TEN);
        for (int i=8; i>=0; i--) window.add(today.plusDays(i),"Rent",EXPENSE,BigDecimal.ONE);
        window.add(today,"Variable",INVESTMENT,null);
        window.add(today.minusDays(1),"Loan",EMI,BigDecimal.TEN);
        var result = window.forecast();
        assertEquals(5,result.upcoming().size());
        assertEquals("Loan",result.upcoming().getFirst().name());
        assertEquals(1,result.overdue());
        assertEquals(8,result.weekCount());
        assertEquals(BigDecimal.valueOf(7),result.weekTotal());
        assertEquals(1,result.weekUnpriced());
        assertEquals(BigDecimal.ONE,window.scheduled);
        assertEquals(BigDecimal.TEN,window.installments);
        assertEquals(BigDecimal.TEN,window.plans);
        assertEquals(1,window.unpriced);
        assertFalse(window.needed(today.plusDays(9)));
    }
}
