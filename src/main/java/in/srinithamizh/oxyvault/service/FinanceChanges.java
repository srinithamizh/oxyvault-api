package in.srinithamizh.oxyvault.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class FinanceChanges {
    private final JdbcTemplate jdbc;
    private final org.springframework.context.ApplicationEventPublisher events;

    // Lock the owner first. Other sessions see the revision only when the write commits.
    @Transactional(propagation = Propagation.MANDATORY)
    public void mark(UUID owner) {
        jdbc.update("update users set finance_revision = finance_revision + 1 where id = ?", owner);
        events.publishEvent(new AccountChanged(owner));
    }
}
