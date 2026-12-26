package in.srinithamizh.oxyvault.service;

import in.srinithamizh.oxyvault.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.async.DeferredResult;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Service
@RequiredArgsConstructor
public class AccountSubscriptions {
    private final NamedParameterJdbcTemplate jdbc;
    private final SocketCapacity capacity;
    private final Set<Subscription> pending = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Set<Stream>> streams = new ConcurrentHashMap<>();

    public record Revision(String revision) {}
    private record Subscription(UUID owner, String since, DeferredResult<Revision> response) {}
    private record State(long finance, long account, long token) {
        String revision() {
            return finance + (account == 0 ? "" : "." + account);
        }
    }

    private final class Stream {
        final UUID owner;
        final long token;
        final long expires;
        final WebSocketSession socket;
        State last;

        Stream(UserPrincipal user, long expires, WebSocketSession socket) {
            owner = user.getId();
            token = user.getTokenVersion();
            this.expires = expires;
            this.socket = socket;
        }

        void close(CloseStatus reason) {
            disconnect(socket);
            try {
                socket.close(reason);
            } catch (IOException | IllegalStateException ignored) {
                // A failed transport may already be closed. Its reservations are gone.
            }
        }

        synchronized void send(State state) {
            try {
                if (System.currentTimeMillis() >= expires || (state != null && state.token != token)) {
                    close(new CloseStatus(4401, "Session ended"));
                } else if (state == null) {
                    socket.sendMessage(new TextMessage("ping"));
                } else if (last == null || state.finance > last.finance || state.account > last.account) {
                    socket.sendMessage(new TextMessage(state.revision()));
                    last = state;
                }
            } catch (IOException | IllegalStateException disconnected) {
                close(CloseStatus.SERVER_ERROR);
            }
        }
    }

    public void subscribe(UserPrincipal user, long expires, WebSocketSession socket) {
        var stream = new Stream(user, expires, socket);
        streams.compute(stream.owner, (id, set) -> {
            // The transport can close while authentication is loading the user.
            if (!capacity.isActive(socket.getId())) return set;
            if (set == null) set = ConcurrentHashMap.newKeySet();
            set.add(stream);
            return set;
        });
        // Register before reading so a concurrent commit cannot fall into a gap.
        checkOwner(stream.owner);
    }

    public void disconnect(WebSocketSession socket) {
        var owner = capacity.release(socket.getId());
        if (owner == null) return;
        streams.computeIfPresent(owner, (key, set) -> {
            set.removeIf(stream -> stream.socket.getId().equals(socket.getId()));
            return set.isEmpty() ? null : set;
        });
    }

    public DeferredResult<Revision> waitForChange(UUID owner, String since) {
        var response = new DeferredResult<Revision>(10000L, new Revision(since));
        var subscription = new Subscription(owner, since, response);
        response.onCompletion(() -> pending.remove(subscription));
        pending.add(subscription);
        try {
            checkOwner(owner);
            return response;
        } catch (RuntimeException failure) {
            pending.remove(subscription);
            throw failure;
        }
    }

    public boolean hasSubscribers() {
        return !streams.isEmpty() || !pending.isEmpty();
    }

    @Scheduled(fixedDelay = 15000)
    public void heartbeat() {
        streams.values().forEach(set -> set.forEach(stream -> stream.send(null)));
    }

    // One batched read per active instance also covers dropped LISTEN notifications.
    @Scheduled(fixedDelay = 10000)
    public void checkChanges() {
        var owners = new HashSet<>(streams.keySet());
        pending.forEach(sub -> owners.add(sub.owner));
        if (!owners.isEmpty()) refresh(owners);
    }

    public void checkOwner(UUID owner) {
        if (streams.containsKey(owner) || pending.stream().anyMatch(sub -> sub.owner.equals(owner))) {
            refresh(Set.of(owner));
        }
    }

    private void refresh(Set<UUID> owners) {
        var states = new HashMap<UUID, State>();
        jdbc.query("select id, finance_revision, account_revision, token_version from users where id in (:owners)",
                Map.of("owners", owners), rs -> {
                    states.put(rs.getObject(1, UUID.class), new State(rs.getLong(2), rs.getLong(3), rs.getLong(4)));
                });
        states.forEach((id, state) -> streams.getOrDefault(id, Set.of()).forEach(stream -> stream.send(state)));
        for (var sub : pending) {
            var state = states.get(sub.owner);
            if (state != null && !state.revision().equals(sub.since) && pending.remove(sub)) {
                sub.response.setResult(new Revision(state.revision()));
            }
        }
    }
}
