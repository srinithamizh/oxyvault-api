package in.srinithamizh.oxyvault.config;

import in.srinithamizh.oxyvault.controller.AccountSocket;
import in.srinithamizh.oxyvault.jwt.JwtAuthenticationFilter;
import in.srinithamizh.oxyvault.jwt.SessionCookie;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.*;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import java.util.Arrays;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableWebSocket
@RequiredArgsConstructor
public class AccountWebSocketConfig implements WebSocketConfigurer, HandshakeInterceptor {
    private final SessionCookie cookie;
    private final AccountSocket socket;

    @Value("${cors.allowed-origins}")
    private String[] origins;

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(socket, "/changes/ws").addInterceptors(this).setAllowedOrigins(origins);
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler handler, Map<String, Object> attributes) {
        var servlet = ((ServletServerHttpRequest) request).getServletRequest();
        String origin = request.getHeaders().getOrigin();
        // Only non-browser clients without cookies may use legacy first-frame authentication.
        if (origin == null && cookie.read(servlet) == null) return true;
        if (origin == null || !Arrays.asList(origins).contains(origin)) {
            response.setStatusCode(HttpStatus.FORBIDDEN);
            return false;
        }
        Object expiry = servlet.getAttribute(JwtAuthenticationFilter.SOCKET_EXPIRY);
        if (expiry == null || request.getPrincipal() == null) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
        attributes.put(JwtAuthenticationFilter.SOCKET_EXPIRY, expiry);
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler handler, Exception exception) {}
}
