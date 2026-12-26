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

    public record Snapshot(BigDecimal liquid, BigDecimal reserved, Breakdown netWorth) {}

    public Snapshot calculate(UUID owner) {
        // Aggregate independently to avoid multiplying balances across loans, accounts and goals.
        return jdbc.queryForObject("""
                select assets.liquid, assets.cards, loans.invested, loans.owed, loans.debt,
                       (select coalesce(sum(saved),0) from savings_goals where owner_id=?) as reserved
                from (
                    select coalesce(sum(case when type in ('BANK','CASH') then balance else 0 end),0) as liquid,
                           coalesce(sum(case when type='CARD' then balance else 0 end),0) as cards
                    from sources where user_id=? and settled_at is null
                ) assets cross join (
                    select coalesce(sum(case when kind is not null then outstanding else 0 end),0) as invested,
                           coalesce(sum(case when kind is null and direction='DEBIT' then outstanding else 0 end),0) as owed,
                           coalesce(sum(case when kind is null and direction='CREDIT' then outstanding else 0 end),0) as debt
                    from loans where user_id=? and deleted_at is null and outstanding>0
                ) loans
                """, (rs,i) -> {
            var liquid = rs.getBigDecimal("liquid");
            var invested = rs.getBigDecimal("invested");
            var owed = rs.getBigDecimal("owed");
            var debt = rs.getBigDecimal("debt");
            var cards = rs.getBigDecimal("cards");
            // Reserved savings remain part of liquid assets for net worth.
            var total = liquid.add(invested).add(owed).subtract(debt).subtract(cards);
            return new Snapshot(liquid, rs.getBigDecimal("reserved"), new Breakdown(invested, owed, debt, cards, total));
        }, owner, owner, owner);
    }
}
