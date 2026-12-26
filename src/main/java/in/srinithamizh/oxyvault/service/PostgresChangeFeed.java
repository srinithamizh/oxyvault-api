package in.srinithamizh.oxyvault.service;

import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.postgresql.PGConnection;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.context.annotation.Profile;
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

    @Scheduled(fixedDelay = 2000)
    public synchronized void start() {
        if (stopped || (listener != null && listener.isAlive()) || !clients.hasSubscribers()) return;
        listener = Thread.ofPlatform().daemon().name("account-notifications").start(this::listen);
    }

    @PreDestroy
    public synchronized void stop() {
        stopped = true;
        if (listener != null) listener.interrupt();
    }

    // LISTEN is session-scoped. Bypass Neon transaction pooling only for
    // the dedicated listener, preserving the database, port and TLS options.
    static String listenerUrl(String jdbcUrl) {
        return jdbcUrl.replaceFirst(
                "^(jdbc:postgresql://ep-[a-z0-9-]+)-pooler(?=(?:[.][a-z0-9-]+)+[.]neon[.]tech(?::[0-9]+)?/)",
                "$1");
    }

    private void listen() {
        String url = listenerUrl(database.getJdbcUrl());
        while (!stopped && clients.hasSubscribers()) {
            // LISTEN is session scoped. Keep one connection per API instance, never one per device.
            try (var connection = DriverManager.getConnection(url,
                    database.getUsername(), database.getPassword());
                 var statement = connection.createStatement()) {
                connection.setAutoCommit(true);
                statement.execute("LISTEN oxyvault_changes");
                var pg = connection.unwrap(PGConnection.class);
                clients.checkChanges(); // cover commits missed during reconnect
                while (!stopped && clients.hasSubscribers()) {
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
                    Thread.sleep(15000);
                } catch (InterruptedException interrupted) {
                    return;
                }
            }
        }
    }
}
