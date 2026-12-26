package in.srinithamizh.oxyvault.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "K_SERVICE=oxyvault",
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
}
