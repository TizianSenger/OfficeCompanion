package de.officecompanion.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zaxxer.hikari.HikariDataSource;
import de.officecompanion.TestConfigs;
import de.officecompanion.demo.DemoMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;

class PersonRepositoryTest {

    @TempDir
    Path home;

    private HikariDataSource open(String key) throws Exception {
        return (HikariDataSource) new DatabaseConfig().dataSource(TestConfigs.props(home.toString()), new DemoMode(false), key);
    }

    private static final String KEY = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff";

    @Test
    void databaseIsEncryptedAndCascadeDeletesEverything() throws Exception {
        long id;
        try (var ds = open(KEY)) {
            var jdbc = new JdbcTemplate(ds);
            new SchemaInitializer(jdbc).init();
            var repo = new PersonRepository(jdbc);
            id = repo.createWithConsent("Anna", "Entwicklerin",
                    new PersonRepository.Consent(Instant.now().toString(), "Darf ich?", "Ja", "1"),
                    List.of(new float[] {0.1f, 0.2f}, new float[] {0.3f, 0.4f}));
            repo.addMemory(id, "fakt", "Trinkt gern Tee", new float[] {1f, 0f});
            repo.addConversation(id, Instant.now(), Instant.now(), "Kurzes Gespräch");

            assertThat(repo.list()).singleElement().satisfies(p -> {
                assertThat(p.name()).isEqualTo("Anna");
                assertThat(p.faceVectors()).isEqualTo(2);
                assertThat(p.memories()).isEqualTo(1);
                assertThat(p.consentAt()).isNotNull();
            });
            assertThat(repo.allFaceVectors()).hasSize(2);
            assertThat(repo.memories(id).getFirst().embedding()).containsExactly(1f, 0f);
        }

        // Datei ist verschlüsselt: kein SQLite-Klartext-Header, kein lesbarer Inhalt
        byte[] raw = Files.readAllBytes(home.resolve("data/officecompanion.db"));
        String text = new String(raw, StandardCharsets.ISO_8859_1);
        assertThat(text).doesNotStartWith("SQLite format 3").doesNotContain("Anna").doesNotContain("Tee");

        // Falscher Schlüssel: nicht lesbar
        try (var ds = open("ffeeddccbbaa99887766554433221100ffeeddccbbaa99887766554433221100")) {
            assertThatThrownBy(() -> new JdbcTemplate(ds).queryForList("SELECT * FROM person")).isNotNull();
        } catch (Exception e) {
            // Öffnen selbst darf auch fehlschlagen
        }

        // Richtiger Schlüssel: Löschen entfernt alles
        try (var ds = open(KEY)) {
            var jdbc = new JdbcTemplate(ds);
            var repo = new PersonRepository(jdbc);
            assertThat(repo.delete(id)).isTrue();
            for (String table : List.of("person", "consent", "face_embedding", "memory", "conversation")) {
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class)).as(table).isZero();
            }
        }
    }
}
