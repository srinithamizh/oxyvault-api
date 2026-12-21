package in.srinithamizh.oxyvault.config;

import in.srinithamizh.oxyvault.controller.AccountSocket;
import in.srinithamizh.oxyvault.jwt.JwtService;
import in.srinithamizh.oxyvault.security.UserPrincipal;
import in.srinithamizh.oxyvault.service.AccountSubscriptions;
import in.srinithamizh.oxyvault.service.CustomUserDetailsService;
import in.srinithamizh.oxyvault.service.SocketCapacity;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.web.socket.*;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SocketResourceTest {
    private final SocketCapacity capacity = new SocketCapacity(1, 1, 1);
    private final AccountSubscriptions clients = new AccountSubscriptions(mock(NamedParameterJdbcTemplate.class), capacity);
    private final JwtService jwt = mock(JwtService.class);
    private final AccountSocket handler = new AccountSocket(capacity, jwt, mock(CustomUserDetailsService.class), clients);

    private WebSocketSession socket(String id) {
        var socket = mock(WebSocketSession.class);
        when(socket.getId()).thenReturn(id);
        when(socket.isOpen()).thenReturn(true);
        when(socket.getRemoteAddress()).thenReturn(new InetSocketAddress("192.0.2.1", 443));
        return socket;
    }

    @Test
    void handshakeAndTransportFailuresReturnCapacity() throws Exception {
        var first = socket("first");
        handler.afterConnectionEstablished(first);
        verify(first).setTextMessageSizeLimit(4096);
        verify(first).setBinaryMessageSizeLimit(4096);
        var rejected = socket("second");
        handler.afterConnectionEstablished(rejected);
        verify(rejected).close(argThat(code -> code.getCode() == 4429));
        handler.handleTransportError(first, new IOException());
        handler.afterConnectionClosed(first, CloseStatus.SERVER_ERROR);
        assertTrue(capacity.reserve(socket("replacement")));
    }

    @Test
    void invalidFramesReleaseCapacityBeforeTokenParsing() throws Exception {
        var text = socket("text");
        handler.afterConnectionEstablished(text);
        handler.handleMessage(text, new TextMessage("x".repeat(4097)));
        verify(text).close(CloseStatus.TOO_BIG_TO_PROCESS);
        var binary = socket("binary");
        handler.afterConnectionEstablished(binary);
        handler.handleMessage(binary, new BinaryMessage(new byte[]{1}));
        verify(binary).close(argThat(code -> code.getCode() == 1003));
        verifyNoInteractions(jwt);
        assertTrue(capacity.reserve(socket("replacement")));
    }

    @Test
    void failedHeartbeatReleasesCapacityEvenWhenCloseFails() throws Exception {
        var first = socket("failed-write");
        var user = mock(UserPrincipal.class);
        when(user.getId()).thenReturn(UUID.randomUUID());
        assertTrue(capacity.reserve(first));
        assertTrue(capacity.authenticate(first.getId(), user.getId()));
        clients.subscribe(user, Long.MAX_VALUE, first);
        doThrow(new IOException()).when(first).sendMessage(any());
        doThrow(new IOException()).when(first).close(any());
        clients.heartbeat();
        clients.heartbeat();
        verify(first, times(1)).sendMessage(any());
        verify(first).close(CloseStatus.SERVER_ERROR);
        assertTrue(capacity.reserve(socket("replacement")));
        assertTrue(capacity.authenticate("replacement", user.getId()));
    }

    @Test
    void simultaneousConnectionsRespectIpAndAccountLimits() {
        var pool = new SocketCapacity(10, 4, 2);
        var user = UUID.randomUUID();
        var sockets = IntStream.range(0, 12).mapToObj(i -> socket("client" + i)).toList();
        var admitted = sockets.parallelStream().filter(pool::reserve).toList();
        assertEquals(4, admitted.size());
        assertEquals(2, admitted.parallelStream().filter(s -> pool.authenticate(s.getId(), user)).count());
        admitted.forEach(s -> pool.release(s.getId()));
        assertTrue(pool.reserve(socket("replacement")));
        assertTrue(pool.authenticate("replacement", user));
    }
}
