package in.srinithamizh.oxyvault.config;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

import java.net.URI;

@Configuration
@Profile("prod")
class ProductionSettings {
    // Check before creating the data source or binding a public port. Never log secret values.
    @Bean
    static BeanFactoryPostProcessor validateProductionSettings(Environment env) {
        return factory -> {
            String key = env.getRequiredProperty("jwt.secret-key");
            if (key.length() < 43 || key.chars().distinct().count() < 12 || key.chars().anyMatch(Character::isWhitespace)) {
                throw new IllegalStateException("Set JWT_SECRET_KEY to a random, Base64-encoded key of at least 32 bytes");
            }
            if (env.getRequiredProperty("spring.datasource.password").isBlank()) {
                throw new IllegalStateException("A database password is required");
            }
            for (String value : env.getRequiredProperty("cors.allowed-origins").split(",", -1)) {
                URI origin = URI.create(value.strip());
                if (!"https".equals(origin.getScheme()) || origin.getHost() == null || origin.getUserInfo() != null
                        || !origin.getPath().isEmpty() || origin.getQuery() != null || origin.getFragment() != null) {
                    throw new IllegalStateException("Production CORS requires explicit HTTPS origins");
                }
            }
        };
    }
}
