package in.srinithamizh.oxyvault.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "K_SERVICE=oxyvault",
        "SESSION_COOKIE_CROSS_SITE=true",
        "spring.datasource.url=jdbc:h2:mem:cloudrun;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.password=test-only-db",
        "jwt.secret-key=only-for-the-isolated-in-memory-production-profile-test-0123456789",
        "cors.allowed-origins=https://ui.example.test"
})
@ActiveProfiles({"test", "prod", "cloudrun"})
class CloudRunTest {
    @Test
    void acceptsInternalHttpHopAndSendsHsts(@LocalServerPort int port) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/health")).build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertEquals(200, response.statusCode(), response.body());
            assertEquals("max-age=31536000", response.headers().firstValue("Strict-Transport-Security").orElseThrow());
        }
    }

    @Test
    void crossSiteLoginIssuesPartitionedCookieAndLoadsProfile(@LocalServerPort int port) throws Exception {
        String base = "http://localhost:" + port;
        String origin = "https://ui.example.test";
        var discard = HttpResponse.BodyHandlers.discarding();
        try (var client = HttpClient.newHttpClient()) {
            var registration = HttpRequest.newBuilder(URI.create(base + "/auth/register")).header("X-OxyVault-Code", "TestOnly1234567890AB")
                    .header("Origin", origin).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("""
                            {"firstName":"Alice","lastName":"Smith","username":"alicecloud",
                             "email":"alice@example.org","password":"Str0ng!Pass"}
                            """)).build();
            assertEquals(201, client.send(registration, discard).statusCode());
            var login = HttpRequest.newBuilder(URI.create(base + "/auth/login")).header("X-OxyVault-Code", "TestOnly1234567890AB")
                    .header("Origin", origin).header("Content-Type", "application/json")
                    .header("X-OxyVault-Client", "web")
                    .POST(HttpRequest.BodyPublishers.ofString("""
                            {"identifier":"alice@example.org","password":"Str0ng!Pass"}
                            """)).build();
            var response = client.send(login, discard);
            assertEquals(200, response.statusCode());
            assertEquals(origin, response.headers().firstValue("Access-Control-Allow-Origin").orElseThrow());
            assertEquals("true", response.headers().firstValue("Access-Control-Allow-Credentials").orElseThrow());
            String cookie = response.headers().firstValue("Set-Cookie").orElseThrow();
            assertTrue(cookie.startsWith("__Host-oxyvault="));
            assertTrue(cookie.contains("Secure") && cookie.contains("HttpOnly"));
            assertTrue(cookie.contains("SameSite=None") && cookie.contains("Partitioned"));
            var profile = HttpRequest.newBuilder(URI.create(base + "/profile")).header("Origin", origin);
            assertEquals(401, client.send(profile.build(), discard).statusCode());
            profile.header("Cookie", cookie.split(";", 2)[0]);
            assertEquals(200, client.send(profile.build(), discard).statusCode());
        }
    }
}
