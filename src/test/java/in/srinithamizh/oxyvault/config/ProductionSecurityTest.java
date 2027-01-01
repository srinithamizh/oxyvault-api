package in.srinithamizh.oxyvault.config;

import in.srinithamizh.oxyvault.service.SocketCapacity;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.socket.WebSocketSession;

import java.net.InetSocketAddress;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:security;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.password=test-only-db",
        "jwt.secret-key=only-for-the-isolated-in-memory-production-profile-test-0123456789",
        "cors.allowed-origins=https://ui.example.test",
        "security.limits.login=10", "security.limits.register=5",
        "security.limits.availability=2", "security.limits.handshakes=2"
})
@AutoConfigureMockMvc
@ActiveProfiles({"test", "prod"})
class ProductionSecurityTest {
    @Autowired MockMvc mvc;

    @Test
    void rejectsPlaintextEvenWithUntrustedForwardingHeaders() throws Exception {
        for (String path : new String[]{"/health", "/changes/ws", "/auth/login"}) {
            mvc.perform(get(path).header("X-Forwarded-Proto", "https"))
                    .andExpect(status().isForbidden()).andExpect(content().json("{\"message\":\"HTTPS required\"}"));
        }
    }

    @Test
    void secureResponsesHaveBrowserProtections() throws Exception {
        mvc.perform(get("/health").secure(true)).andExpect(status().isOk())
                .andExpect(header().string("Strict-Transport-Security", "max-age=31536000"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().exists("Content-Security-Policy"))
                .andExpect(header().exists("Permissions-Policy"));
    }

    @Test
    void limitsPublicRoutesSeparatelyAndLeavesPreflightAvailable() throws Exception {
        for (String path : new String[]{"/auth/login", "/auth/register", "/auth/validate-username", "/changes/ws"}) {
            boolean write = path.equals("/auth/login") || path.equals("/auth/register");
            int limit = path.equals("/auth/login") ? 10 : path.equals("/auth/register") ? 5 : 2;
            for (int i = 0; i <= limit; i++) {
                var result = mvc.perform((write ? post(path).header("X-OxyVault-Client", "web") : get(path)).header("X-OxyVault-Code", "TestOnly1234567890AB").secure(true)
                        .header("X-Forwarded-For", "192.0.2." + i));
                if (i < limit) result.andExpect(status().isBadRequest());
                else result.andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"));
            }
            mvc.perform(options(path).secure(true).header("Origin", "https://ui.example.test")
                    .header("Access-Control-Request-Method", write ? "POST" : "GET")).andExpect(status().isOk());
        }
    }

    @Test
    void throttlesValidRegistrationAndLoginIndependently() throws Exception {
        String prefix = "test" + UUID.randomUUID().toString().substring(0, 8);
        for (int i = 0; i <= 5; i++) {
            String name = prefix + i;
            var result = mvc.perform(post("/auth/register").header("X-OxyVault-Code", "TestOnly1234567890AB").secure(true)
                    .with(request -> { request.setRemoteAddr("192.0.2.70"); return request; })
                    .contentType("application/json").content("""
                        {"firstName":"Test","lastName":"User","username":"%s",
                         "email":"%s@example.org","password":"Str0ng!Pass"}
                        """.formatted(name, name)));
            if (i < 5) result.andExpect(status().isCreated());
            else result.andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"));
        }
        for (int i = 0; i <= 10; i++) {
            var result = mvc.perform(post("/auth/login").header("X-OxyVault-Code", "TestOnly1234567890AB").header("X-OxyVault-Client", "web").secure(true)
                    .with(request -> { request.setRemoteAddr("192.0.2.70"); return request; })
                    .contentType("application/json").content("""
                        {"identifier":"%s0","password":"Str0ng!Pass"}
                        """.formatted(prefix)));
            if (i < 10) result.andExpect(status().isOk());
            else result.andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"))
                    .andExpect(jsonPath("$.accessToken").doesNotExist());
        }
    }

    @Test
    void missingOrWeakSecretsAndHttpOriginsAreRejected() {
        var env = new MockEnvironment();
        var validator = ProductionSettings.validateProductionSettings(env);
        assertThrows(IllegalStateException.class, () -> validator.postProcessBeanFactory(null));
        env.setProperty("jwt.secret-key", "x".repeat(64));
        assertThrows(IllegalStateException.class, () -> validator.postProcessBeanFactory(null));
        env.setProperty("jwt.secret-key", UUID.randomUUID().toString() + UUID.randomUUID());
        env.setProperty("spring.datasource.password", "test-only");
        env.setProperty("cors.allowed-origins", "http://example.org");
        assertThrows(IllegalStateException.class, () -> validator.postProcessBeanFactory(null));
        env.setProperty("cors.allowed-origins", "https://example.org");
        assertDoesNotThrow(() -> validator.postProcessBeanFactory(null));
    }

    private WebSocketSession socket(String id, String ip) {
        var session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn(id);
        when(session.getRemoteAddress()).thenReturn(new InetSocketAddress(ip, 5000));
        return session;
    }

    @Test
    void socketSlotsAreBoundedAndReleasedExactlyOnce() {
        var capacity = new SocketCapacity(2, 1, 1);
        UUID user = UUID.randomUUID();
        assertTrue(capacity.reserve(socket("a", "192.0.2.1")));
        assertFalse(capacity.reserve(socket("b", "192.0.2.1")));
        assertTrue(capacity.reserve(socket("c", "192.0.2.2")));
        assertFalse(capacity.reserve(socket("d", "192.0.2.3")));
        assertTrue(capacity.authenticate("a", user));
        assertFalse(capacity.authenticate("c", user));
        capacity.release("a");
        capacity.release("a");
        assertTrue(capacity.authenticate("c", user));
        assertTrue(capacity.reserve(socket("b", "192.0.2.1")));
    }
}
