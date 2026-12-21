package in.srinithamizh.oxyvault.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketSession;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Reserve an IP slot at connection time and an account slot only after authentication. */
@Component
public class SocketCapacity {
    private record Slot(String ip, UUID user) {}
    private final Map<String, Slot> slots = new HashMap<>();
    private final Map<String, Integer> byIp = new HashMap<>();
    private final Map<UUID, Integer> byUser = new HashMap<>();
    private final int total, perIp, perUser;

    public SocketCapacity(@Value("${security.sockets.total:1000}") int total,
                          @Value("${security.sockets.per-ip:40}") int perIp,
                          @Value("${security.sockets.per-user:8}") int perUser) {
        if (Math.min(total, Math.min(perIp, perUser)) < 1) {
            throw new IllegalArgumentException("Connection limits must be positive");
        }
        this.total = total;
        this.perIp = perIp;
        this.perUser = perUser;
    }

    public synchronized boolean reserve(WebSocketSession session) {
        var address = session.getRemoteAddress();
        String ip = address == null ? "unknown" : address.getHostString();
        if (slots.size() >= total || byIp.getOrDefault(ip, 0) >= perIp || slots.containsKey(session.getId())) {
            return false;
        }
        slots.put(session.getId(), new Slot(ip, null));
        byIp.merge(ip, 1, Integer::sum);
        return true;
    }

    public synchronized boolean authenticate(String sessionId, UUID user) {
        var slot = slots.get(sessionId);
        if (slot == null || slot.user != null || byUser.getOrDefault(user, 0) >= perUser) return false;
        slots.put(sessionId, new Slot(slot.ip, user));
        byUser.merge(user, 1, Integer::sum);
        return true;
    }

    public synchronized boolean isActive(String sessionId) {
        return slots.containsKey(sessionId);
    }

    public synchronized UUID release(String sessionId) {
        var slot = slots.remove(sessionId);
        if (slot == null) return null;
        byIp.computeIfPresent(slot.ip, (ip, n) -> n == 1 ? null : n - 1);
        if (slot.user != null) byUser.computeIfPresent(slot.user, (id, n) -> n == 1 ? null : n - 1);
        return slot.user;
    }
}
