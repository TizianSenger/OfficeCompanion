package de.officecompanion.db;

import jakarta.annotation.PostConstruct;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Legt das Schema an (idempotent). Alle personenbezogenen Daten hängen per ON DELETE CASCADE an person. */
@Component
public class SchemaInitializer {

    private static final String[] SCHEMA = {
        """
        CREATE TABLE IF NOT EXISTS person (
            id          INTEGER PRIMARY KEY AUTOINCREMENT,
            name        TEXT NOT NULL,
            rolle       TEXT,
            erstellt_am TEXT NOT NULL
        )""",
        """
        CREATE TABLE IF NOT EXISTS consent (
            id                       INTEGER PRIMARY KEY AUTOINCREMENT,
            person_id                INTEGER NOT NULL REFERENCES person(id) ON DELETE CASCADE,
            zeitpunkt                TEXT NOT NULL,
            wortlaut_der_frage       TEXT NOT NULL,
            antwort                  TEXT NOT NULL,
            version_des_hinweistexts TEXT NOT NULL
        )""",
        """
        CREATE TABLE IF NOT EXISTS face_embedding (
            id          INTEGER PRIMARY KEY AUTOINCREMENT,
            person_id   INTEGER NOT NULL REFERENCES person(id) ON DELETE CASCADE,
            vektor      BLOB NOT NULL,
            erstellt_am TEXT NOT NULL
        )""",
        """
        CREATE TABLE IF NOT EXISTS memory (
            id             INTEGER PRIMARY KEY AUTOINCREMENT,
            person_id      INTEGER NOT NULL REFERENCES person(id) ON DELETE CASCADE,
            typ            TEXT NOT NULL CHECK (typ IN ('fakt', 'notiz', 'gespraechszusammenfassung')),
            text           TEXT NOT NULL,
            text_embedding BLOB,
            erstellt_am    TEXT NOT NULL
        )""",
        """
        CREATE TABLE IF NOT EXISTS conversation (
            id              INTEGER PRIMARY KEY AUTOINCREMENT,
            person_id       INTEGER NOT NULL REFERENCES person(id) ON DELETE CASCADE,
            start           TEXT NOT NULL,
            ende            TEXT NOT NULL,
            zusammenfassung TEXT
        )""",
        """
        CREATE TABLE IF NOT EXISTS setting (
            key   TEXT PRIMARY KEY,
            value TEXT NOT NULL
        )""",
        "CREATE INDEX IF NOT EXISTS idx_face_person ON face_embedding(person_id)",
        "CREATE INDEX IF NOT EXISTS idx_memory_person ON memory(person_id)"
    };

    private final JdbcTemplate jdbc;

    public SchemaInitializer(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @PostConstruct
    public void init() {
        for (String sql : SCHEMA) {
            jdbc.execute(sql);
        }
    }
}
