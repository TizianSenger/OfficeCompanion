package de.officecompanion.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.import=optional:file:./does-not-exist.json[.yaml]",
        "officecompanion.services.autostart=false",
        "officecompanion.home=target/test-home"})
class HealthControllerTest {

    @Autowired
    TestRestTemplate rest;

    @Test
    @SuppressWarnings("unchecked")
    void healthIsUp() {
        Map<String, String> body = rest.getForObject("/api/health", Map.class);
        assertThat(body).containsEntry("status", "UP");
    }
}
