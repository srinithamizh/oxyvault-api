package in.srinithamizh.oxyvault.controller;

import in.srinithamizh.oxyvault.jwt.JwtService;
import in.srinithamizh.oxyvault.service.AccountSubscriptions;
import in.srinithamizh.oxyvault.service.SocketCapacity;
import in.srinithamizh.oxyvault.service.CustomUserDetailsService;
import io.jsonwebtoken.JwtException;
import in.srinithamizh.oxyvault.jwt.JwtAuthenticationFilter;
import in.srinithamizh.oxyvault.security.UserPrincipal;
import org.springframework.security.core.Authentication;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.*;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.socket.adapter.NativeWebSocketSession;
import jakarta.websocket.Session;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

@Component
@RequiredArgsConstructor
public class AccountSocket extends TextWebSocketHandler {
    private static final CloseStatus UNAUTHORIZED = new CloseStatus(4401, "Authentication required");
    private static final CloseStatus BUSY = new CloseStatus(4429, "Connection limit reached");
    private final SocketCapacity capacity;
    private final JwtService jwt;
    private final CustomUserDetailsService users;
    private final AccountSubscriptions clients;
    private final Map<WebSocketSession, Long> waiting = new ConcurrentHashMap<>();
    private static final long AUTH_TIMEOUT = TimeUnit.SECONDS.toNanos(5);
    private static final int MAX_MESSAGE = 4096;

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws IOException {
        if (!capacity.reserve(session)) {
            session.close(BUSY);
            return;
        }
        try {
            session.setTextMessageSizeLimit(MAX_MESSAGE);
            session.setBinaryMessageSizeLimit(MAX_MESSAGE);
            if (session instanceof NativeWebSocketSession nativeSocket) {
                Session transport = nativeSocket.getNativeSession(Session.class);
                if (transport != null) {
                    transport.getUserProperties().put("org.apache.tomcat.websocket.BLOCKING_SEND_TIMEOUT", 5000L);
                }
            }
            if (session.getAttributes().get(JwtAuthenticationFilter.SOCKET_EXPIRY) instanceof Long expiry) {
                if (!(session.getPrincipal() instanceof Authentication auth)
                        || !(auth.getPrincipal() instanceof UserPrincipal user)) {
                    reject(session, UNAUTHORIZED);
                    return;
                }
                if (!capacity.authenticate(session.getId(), user.getId())) {
                    reject(session, BUSY);
                    return;
                }
                clients.subscribe(user, expiry, session);
            } else {
                waiting.put(session, System.nanoTime());
            }
            if (!session.isOpen()) remove(session);
        } catch (RuntimeException error) {
            remove(session);
            throw error;
        }
    }

    @Scheduled(fixedDelay = 1000)
    public void expireUnauthenticated() {
        waiting.forEach((session, start) -> {
            if (System.nanoTime() - start >= AUTH_TIMEOUT && waiting.remove(session, start)) {
                try {
                    reject(session, UNAUTHORIZED);
                } catch (IOException ignored) {
                    // The peer already disconnected.
                }
            }
        });
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws IOException {
        Long started = waiting.remove(session);
        if (started == null) {
            reject(session, CloseStatus.POLICY_VIOLATION);
            return;
        }
        if (System.nanoTime() - started >= AUTH_TIMEOUT) {
            reject(session, UNAUTHORIZED);
            return;
        }
        if (message.getPayloadLength() > MAX_MESSAGE) {
            reject(session, CloseStatus.TOO_BIG_TO_PROCESS);
            return;
        }
        try {
            var claims = jwt.extractClaims(message.getPayload());
            if (claims.getSubject() == null || claims.getExpiration() == null) {
                reject(session, UNAUTHORIZED);
                return;
            }
            var user = users.loadByUsername(claims.getSubject());
            if (!jwt.isTokenVersionCurrent(claims, user)) {
                reject(session, UNAUTHORIZED);
                return;
            }
            if (!capacity.authenticate(session.getId(), user.getId())) {
                reject(session, BUSY);
                return;
            }
            clients.subscribe(user, claims.getExpiration().getTime(), session);
            if (!session.isOpen()) remove(session);
        } catch (JwtException | IllegalArgumentException | UsernameNotFoundException invalid) {
            reject(session, UNAUTHORIZED);
        } catch (RuntimeException error) {
            remove(session);
            throw error;
        }
    }

    @Override
    protected void handleBinaryMessage(WebSocketSession session, BinaryMessage message) {
        remove(session);
        super.handleBinaryMessage(session, message);
    }

    private void reject(WebSocketSession session, CloseStatus reason) throws IOException {
        remove(session);
        session.close(reason);
    }

    private void remove(WebSocketSession session) {
        waiting.remove(session);
        clients.disconnect(session);
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable error) throws IOException {
        reject(session, CloseStatus.SERVER_ERROR);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        remove(session);
    }
}
