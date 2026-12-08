package de.officecompanion.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.officecompanion.db.PersonRepository;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.import=optional:file:./does-not-exist.json[.yaml]",
        "officecompanion.services.autostart=false",
        "officecompanion.home=target/admin-test-home"})
class AdminApiTest {

    @Autowired
    TestRestTemplate rest;

    @Autowired
    PersonRepository persons;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ObjectMapper mapper;

    private HttpEntity<Object> json(Object body, String token) {
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.set("X-OC-Admin", token);
        }
        return new HttpEntity<>(body, headers);
    }

    @Test
    void pinSettingsAndPersonManagement() throws Exception {
        jdbc.update("DELETE FROM setting");
        jdbc.update("DELETE FROM person");

        assertThat(rest.getForObject("/api/admin/status", Map.class)).containsEntry("pinSet", false);
        // Ohne Anmeldung: kein Zugriff
        assertThat(rest.getForEntity("/api/admin/persons", String.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        // Ungültige PIN wird abgelehnt
        assertThat(rest.postForEntity("/api/admin/setup", json(Map.of("pin", "12"), null), String.class).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);

        String token = rest.postForObject("/api/admin/setup", json(Map.of("pin", "4711"), null), Map.class).get("token").toString();
        assertThat(rest.postForEntity("/api/admin/login", json(Map.of("pin", "0000"), null), String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        String token2 = rest.postForObject("/api/admin/login", json(Map.of("pin", "4711"), null), Map.class).get("token").toString();
        assertThat(token2).isNotEqualTo(token);

        // Einstellungen lesen, ändern (wird in config.json geschrieben)
        JsonNode settings = mapper.readTree(rest.exchange("/api/admin/settings", HttpMethod.GET, json(null, token2), String.class).getBody());
        assertThat(settings.path("llm").path("provider").asText()).isEqualTo("ollama");
        var changed = (com.fasterxml.jackson.databind.node.ObjectNode) settings;
        ((com.fasterxml.jackson.databind.node.ObjectNode) changed.path("llm")).put("model", "qwen3.6:27b");
        var saved = rest.exchange("/api/admin/settings", HttpMethod.PUT, json(changed, token2), String.class);
        assertThat(saved.getStatusCode()).isEqualTo(HttpStatus.OK);
        String config = Files.readString(Path.of("target/admin-test-home/config.json"), StandardCharsets.UTF_8);
        assertThat(config).contains("\"model\" : \"qwen3.6:27b\"");

        // Datenschutz: entfernte LLM-Adressen werden abgelehnt
        ((com.fasterxml.jackson.databind.node.ObjectNode) changed.path("llm")).put("base-url", "x");
        ((com.fasterxml.jackson.databind.node.ObjectNode) changed.path("llm")).put("baseUrl", "http://8.8.8.8:11434"); // Internet-Adresse
        var remote = rest.exchange("/api/admin/settings", HttpMethod.PUT, json(changed, token2), String.class);
        assertThat(remote.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(remote.getBody()).contains("local network");

        // Personen: anlegen (wie nach dem Kennenlernen), ansehen, Erinnerung hinzufügen/löschen, Person löschen
        long id = persons.createWithConsent("Anna", "Entwicklerin",
                new PersonRepository.Consent(Instant.now().toString(), "Frage", "Ja", "1"), List.of(new float[] {1f, 0f}));
        JsonNode list = mapper.readTree(rest.exchange("/api/admin/persons", HttpMethod.GET, json(null, token2), String.class).getBody());
        assertThat(list).hasSize(1);
        assertThat(list.get(0).path("faceVectors").asInt()).isEqualTo(1);

        var added = rest.exchange("/api/admin/persons/" + id + "/memories", HttpMethod.POST,
                json(Map.of("type", "notiz", "text", "Hat Geburtstag im Mai"), token2), Map.class);
        assertThat(added.getStatusCode()).isEqualTo(HttpStatus.OK);
        long memoryId = ((Number) added.getBody().get("id")).longValue();
        JsonNode detail = mapper.readTree(rest.exchange("/api/admin/persons/" + id, HttpMethod.GET, json(null, token2), String.class).getBody());
        assertThat(detail.path("memories").get(0).path("text").asText()).isEqualTo("Hat Geburtstag im Mai");
        assertThat(rest.exchange("/api/admin/memories/" + memoryId, HttpMethod.DELETE, json(null, token2), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.OK);

        assertThat(rest.exchange("/api/admin/persons/" + id, HttpMethod.DELETE, json(null, token2), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(persons.list()).isEmpty();
        assertThat(persons.allFaceVectors()).isEmpty();
    }

    @Test
    void foreignOriginIsRejected() {
        var headers = new HttpHeaders();
        headers.setOrigin("https://evil.example.com");
        var response = rest.exchange("/api/admin/status", HttpMethod.GET, new HttpEntity<>(headers), String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }
}
