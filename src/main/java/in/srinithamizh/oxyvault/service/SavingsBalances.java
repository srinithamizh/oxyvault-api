package in.srinithamizh.oxyvault.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class SavingsBalances {
    private final JdbcTemplate jdbc;

    public BigDecimal liquid(UUID owner) {
        return jdbc.queryForObject("""
                select coalesce(sum(balance),0) from sources where user_id=? and type in ('BANK','CASH')
                and settled_at is null
                """,BigDecimal.class,owner);
    }

    public BigDecimal reserved(UUID owner) {
        return jdbc.queryForObject("select coalesce(sum(saved),0) from savings_goals where owner_id=?",
                BigDecimal.class,owner);
    }
}
