package in.srinithamizh.oxyvault.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PostgresChangeFeedTest {
    @Test
    void usesDirectNeonEndpointWithoutChangingDatabasePortOrTls() {
        for (String port : new String[]{"", ":5432"}) {
            String suffix = ".us-east-2.aws.neon.tech" + port + "/app?sslmode=verify-full&applicationName=api-pooler";
            String direct = "jdbc:postgresql://ep-test-123" + suffix;
            assertEquals(direct, PostgresChangeFeed.listenerUrl("jdbc:postgresql://ep-test-123-pooler" + suffix));
            assertEquals(direct, PostgresChangeFeed.listenerUrl(direct));
        }
    }

    @Test
    void leavesUnrelatedHostsAndMultiHostUrlsUnchanged() {
        for (String url : new String[]{
                "jdbc:postgresql://localhost:5432/db",
                "jdbc:postgresql://ep-test-pooler.region.neon.tech.example.org/db",
                "jdbc:postgresql://ep-test-pooler.region.neon.tech,other/db",
                "jdbc:postgresql://example.org/ep-test-pooler.region.neon.tech/db"}) {
            assertEquals(url, PostgresChangeFeed.listenerUrl(url));
        }
    }
}
