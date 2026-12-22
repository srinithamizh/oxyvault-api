package in.srinithamizh.oxyvault.service;

import in.srinithamizh.oxyvault.dto.*;
import in.srinithamizh.oxyvault.entity.AccountTransfer;
import in.srinithamizh.oxyvault.entity.Transaction;
import in.srinithamizh.oxyvault.enums.CategoryType;
import in.srinithamizh.oxyvault.enums.Currency;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;

@Component
@RequiredArgsConstructor
class ReportLedger {
    private final NamedParameterJdbcTemplate jdbc;
    private final EntityManager em;

    // Page the combined journal before loading details. A transfer has one immutable
    // backing record, even when both sides appear in the same report.
    record Key(UUID id, String kind, Instant date, BigDecimal amount) {
        boolean transfer() { return kind.startsWith("TRANSFER_"); }
        boolean outgoing() { return kind.equals("TRANSFER_OUT"); }
    }

    record Totals(long count, Instant first, Instant last, BigDecimal income, BigDecimal expense) {}

    class Filter {
        private final Map<String,Object> params = new HashMap<>();
        private final String sql;

        Filter(UUID owner, UUID source, UUID payment, UUID category, CategoryType type, Instant from, Instant to) {
            params.put("owner", owner);
            String journal = """
                    select t.id, t.created_at, t.source_id, t.amount, cast(c.type as varchar(20)) as kind
                    from transactions t join categories c on c.id=t.category_id where t.user_id=:owner
                    """;
            if (payment != null) { journal += " and t.payment_id=:payment"; params.put("payment",payment); }
            if (category != null) { journal += " and t.category_id=:category"; params.put("category",category); }
            if (type != null) { journal += " and c.type=:type"; params.put("type",type.name()); }
            if (payment == null && category == null && type == null) {
                journal += """
                        union all select id,created_at,origin_id,amount,'TRANSFER_OUT' from account_transfers where owner_id=:owner
                        union all select id,created_at,destination_id,amount,'TRANSFER_IN' from account_transfers where owner_id=:owner
                        """;
            }
            String filtered = " from (" + journal + ") journal where 1=1";
            if (source != null) { filtered += " and source_id=:source"; params.put("source",source); }
            if (from != null) { filtered += " and created_at>=:start"; params.put("start",Timestamp.from(from)); }
            if (to != null) { filtered += " and created_at<=:endDate"; params.put("endDate",Timestamp.from(to)); }
            sql = filtered;
        }

        List<Key> page(long offset, int size, boolean chronological) {
            var args = new HashMap<>(params);
            args.put("limitRows",size);
            args.put("skipRows",offset);
            String order = chronological ? " order by created_at, case when kind='INCOME' then 0 else 1 end, id, kind desc" : " order by created_at desc, id desc, kind";
            return jdbc.query("select *" + sql + order + " limit :limitRows offset :skipRows",args,
                    (rs,i) -> new Key(rs.getObject("id",UUID.class),rs.getString("kind"),
                            rs.getTimestamp("created_at").toInstant(),rs.getBigDecimal("amount")));
        }

        Totals totals(LocalDate day, ZoneId zone) {
            var args = new HashMap<>(params);
            String range = "";
            if (day != null) {
                args.put("dayStart",Timestamp.from(day.atStartOfDay(zone).toInstant()));
                args.put("dayEnd",Timestamp.from(day.plusDays(1).atStartOfDay(zone).toInstant()));
                range = " and created_at>=:dayStart and created_at<:dayEnd";
            }
            return jdbc.queryForObject("""
                    select count(*), min(created_at), max(created_at),
                    coalesce(sum(case when kind='INCOME' then amount else 0 end),0),
                    coalesce(sum(case when kind='EXPENSE' then amount else 0 end),0)
                    """ + sql + range,args,(rs,i) -> new Totals(rs.getLong(1),
                    rs.getTimestamp(2)==null ? null : rs.getTimestamp(2).toInstant(),
                    rs.getTimestamp(3)==null ? null : rs.getTimestamp(3).toInstant(),
                    rs.getBigDecimal(4),rs.getBigDecimal(5)));
        }
    }

    record Entry(Key key, Transaction tx, AccountTransfer transfer) {
        String description() {
            return key.outgoing() ? "Transfer to " + transfer.destination : "Transfer from " + transfer.origin;
        }

        String account() { return key.outgoing() ? transfer.origin : transfer.destination; }

        StatementPage.Row statement() {
            String amount = key.amount.setScale(2).toPlainString();
            if (key.transfer()) return new StatementPage.Row(key.date,key.kind,description(),amount,account(),key.outgoing() ? "Transfer Out" : "Transfer In","");
            return new StatementPage.Row(key.date,key.kind,tx.getDescription(),amount,tx.getSource().getName(),
                    tx.getCategory().getName(),tx.getPayment().getName());
        }

        TransactionResponse movement() {
            var id = UUID.nameUUIDFromBytes((key.id + key.kind).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return new TransactionResponse(id,description(),key.amount,key.outgoing() ? transfer.originId : transfer.destinationId,
                    null,null,Currency.INR,null,key.date,key.date,null,null,null,
                    new TransactionResponse.Transfer(key.id,key.kind,account()));
        }
    }

    List<Entry> details(UUID owner, List<Key> keys) {
        var transactions = new HashMap<UUID,Transaction>();
        var transfers = new HashMap<UUID,AccountTransfer>();
        var ids = keys.stream().filter(k -> !k.transfer()).map(Key::id).toList();
        var moves = keys.stream().filter(Key::transfer).map(Key::id).distinct().toList();
        if (!ids.isEmpty()) em.createQuery("""
                select t from Transaction t join fetch t.category join fetch t.source join fetch t.payment
                where t.user.id=:owner and t.id in :ids
                """,Transaction.class).setParameter("owner",owner).setParameter("ids",ids)
                .getResultList().forEach(t -> transactions.put(t.getId(),t));
        if (!moves.isEmpty()) em.createQuery("from AccountTransfer where ownerId=:owner and id in :ids",AccountTransfer.class)
                .setParameter("owner",owner).setParameter("ids",moves).getResultList().forEach(t -> transfers.put(t.id,t));
        return keys.stream().map(k -> new Entry(k,transactions.get(k.id),transfers.get(k.id))).toList();
    }
}
