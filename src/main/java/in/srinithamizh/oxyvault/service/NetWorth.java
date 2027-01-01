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
    private final in.srinithamizh.oxyvault.crypto.EncryptedText.LoanName loanNames;

    public record Breakdown(BigDecimal investments, BigDecimal receivable, BigDecimal borrowed,
                            BigDecimal cards, BigDecimal total) {}

    public record Snapshot(BigDecimal liquid, BigDecimal reserved, Breakdown netWorth, String financeRevision) {}

    public record Investment(UUID id, String name, String kind, BigDecimal principal, java.time.LocalDate maturityDate) {}
    public record Details(BigDecimal liquid, Breakdown netWorth, java.util.List<Investment> investments, String financeRevision) {}

    @org.springframework.transaction.annotation.Transactional(readOnly = true,
            isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Details details(UUID owner) {
        var balances = calculate(owner);
        var investments = jdbc.query("""
                select id, name, kind, outstanding, maturity_date from loans
                where user_id=? and deleted_at is null and outstanding>0 and kind is not null
                """, (rs, i) -> new Investment(rs.getObject(1, UUID.class), loanNames.convertToEntityAttribute(rs.getString(2)), rs.getString(3),
                        rs.getBigDecimal(4), rs.getObject(5, java.time.LocalDate.class)), owner);
        investments.sort(java.util.Comparator.comparing(Investment::maturityDate,
                        java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder()))
                .thenComparing(Investment::name, java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder()))
                .thenComparing(Investment::id));
        return new Details(balances.liquid(), balances.netWorth(), investments, balances.financeRevision());
    }

    public Snapshot calculate(UUID owner) {
        // Aggregate independently to avoid multiplying balances across loans, accounts and goals.
        return jdbc.queryForObject("""
                select assets.liquid, assets.cards, loans.invested, loans.owed, loans.debt,
                       (select coalesce(sum(saved),0) from savings_goals where owner_id=?) as reserved,
                       (select finance_revision from users where id=?) as revision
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
            return new Snapshot(liquid, rs.getBigDecimal("reserved"), new Breakdown(invested, owed, debt, cards, total), rs.getString("revision"));
        }, owner, owner, owner, owner);
    }
}
