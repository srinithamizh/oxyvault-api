package in.srinithamizh.oxyvault.service;

import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.postgresql.PGConnection;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import java.sql.DriverManager;
import java.util.UUID;

@Component
@Profile("!test")
@RequiredArgsConstructor
@Slf4j
public class PostgresChangeFeed {
    private final JdbcTemplate jdbc;
    private final JdbcConnectionDetails database;
    private final AccountSubscriptions clients;
    private volatile boolean stopped;
    private Thread listener;

    // PostgreSQL delivers NOTIFY only after commit and folds duplicate payloads in one transaction.
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void publish(AccountChanged event) {
        jdbc.queryForObject("select pg_notify('oxyvault_changes', ?)", String.class,
                event.owner() == null ? "directory" : event.owner().toString());
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        listener = Thread.ofPlatform().daemon().name("account-notifications").start(this::listen);
    }

    @PreDestroy
    public void stop() {
        stopped = true;
        if (listener != null) listener.interrupt();
    }

    private void listen() {
        while (!stopped) {
            // LISTEN is session scoped. Keep one connection per API instance, never one per device.
            try (var connection = DriverManager.getConnection(database.getJdbcUrl(),
                    database.getUsername(), database.getPassword());
                 var statement = connection.createStatement()) {
                connection.setAutoCommit(true);
                statement.execute("LISTEN oxyvault_changes");
                var pg = connection.unwrap(PGConnection.class);
                clients.checkChanges(); // cover commits missed during reconnect
                while (!stopped) {
                    var notifications = pg.getNotifications(2000);
                    if (notifications == null) continue;
                    for (var notification : notifications) {
                        String key = notification.getParameter();
                        if ("directory".equals(key)) clients.checkChanges();
                        else clients.checkOwner(UUID.fromString(key));
                    }
                }
                statement.execute("UNLISTEN oxyvault_changes");
            } catch (Exception ex) {
                if (stopped) return;
                log.warn("Account notification connection failed. Reconnecting.", ex);
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException interrupted) {
                    return;
                }
            }
        }
    }
}
