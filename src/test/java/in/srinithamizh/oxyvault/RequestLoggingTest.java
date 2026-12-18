package in.srinithamizh.oxyvault;

import in.srinithamizh.oxyvault.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.sql.SQLException;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class RequestLoggingTest {
    @Autowired
    MockMvc mvc;

    @Test
    void securityFailureHasTraceableIdWithoutRequestSecrets(CapturedOutput output) throws Exception {
        var response = mvc.perform(get("/transactions?private=privateQueryMarker")
                        .header("Authorization", "Bearer privateTokenMarker"))
                .andExpect(status().isUnauthorized())
                .andReturn().getResponse();
        String id = response.getHeader("X-Request-Id");
        assertThat(UUID.fromString(id)).isNotNull();
        assertThat(output.getAll()).contains("requestId=" + id, "GET route=/transactions status=401")
                .doesNotContain("privateTokenMarker", "privateQueryMarker");
        assertThat(MDC.get("requestId")).isNull();
    }

    @Test
    void databaseFailureLogsSqlStateWithoutRowData(CapturedOutput output) {
        new GlobalExceptionHandler().handleGenericException(
                new RuntimeException(new SQLException("privateRowMarker", "23502")));
        assertThat(output.getAll()).contains("sqlState=23502").doesNotContain("privateRowMarker");
    }
}
