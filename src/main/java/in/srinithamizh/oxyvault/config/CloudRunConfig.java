package in.srinithamizh.oxyvault.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.tomcat.TomcatConnectorCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("prod & cloudrun")
@ConditionalOnProperty("K_SERVICE")
class CloudRunConfig {
    // Cloud Run terminates TLS. Only enable this profile with HTTPS-only ingress.
    @Bean
    TomcatConnectorCustomizer cloudRunHttps() {
        return connector -> {
            connector.setScheme("https");
            connector.setSecure(true);
            connector.setProxyPort(443);
        };
    }
}
