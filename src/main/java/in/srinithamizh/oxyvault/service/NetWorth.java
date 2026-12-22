package in.srinithamizh.oxyvault.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class NetWorth {
    private final JdbcTemplate jdbc;

    public record Breakdown(BigDecimal investments, BigDecimal receivable, BigDecimal borrowed,
                            BigDecimal cards, BigDecimal total) {}

    public Breakdown calculate(UUID owner, BigDecimal liquid) {
        // Legacy loan sources are already represented by loans. Goal reserves remain in liquid assets.
        return jdbc.queryForObject("""
                select coalesce(sum(case when kind is not null then outstanding else 0 end),0),
                       coalesce(sum(case when kind is null and direction='DEBIT' then outstanding else 0 end),0),
                       coalesce(sum(case when kind is null and direction='CREDIT' then outstanding else 0 end),0),
                       (select coalesce(sum(balance),0) from sources where user_id=? and type='CARD' and settled_at is null)
                from loans where user_id=? and deleted_at is null and outstanding>0
                """, (rs,i) -> {
            var invested = rs.getBigDecimal(1);
            var owed = rs.getBigDecimal(2);
            var debt = rs.getBigDecimal(3);
            var cards = rs.getBigDecimal(4);
            return new Breakdown(invested, owed, debt, cards, liquid.add(invested).add(owed).subtract(debt).subtract(cards));
        }, owner, owner);
    }
}
