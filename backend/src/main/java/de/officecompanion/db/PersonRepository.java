package de.officecompanion.db;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Personen, Einwilligungen, Gesichtsvektoren, Erinnerungen und Gespräche. */
@Repository
public class PersonRepository {

    public record Person(long id, String name, String role, String createdAt) {
    }

    public record PersonSummary(long id, String name, String role, String createdAt,
                                int faceVectors, int memories, int conversations, String consentAt) {
    }

    public record Consent(String timestamp, String question, String answer, String noticeVersion) {
    }

    public record FaceVector(long personId, float[] vector) {
    }

    public record Memory(long id, long personId, String type, String text, float[] embedding, String createdAt) {
    }

    public record Conversation(long id, String start, String end, String summary) {
    }

    private final JdbcTemplate jdbc;

    public PersonRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static String now() {
        return Instant.now().toString();
    }

    // ---- Personen ------------------------------------------------------------------------

    /** Legt eine Person mit Einwilligung und Gesichtsvektoren in einer Transaktion an. */
    @Transactional
    public long createWithConsent(String name, String role, Consent consent, List<float[]> faceVectors) {
        var keys = new GeneratedKeyHolder();
        String created = now();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO person (name, rolle, erstellt_am) VALUES (?, ?, ?)", Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, name);
            ps.setString(2, role);
            ps.setString(3, created);
            return ps;
        }, keys);
        long id = keys.getKey().longValue();
        jdbc.update("INSERT INTO consent (person_id, zeitpunkt, wortlaut_der_frage, antwort, version_des_hinweistexts) "
                + "VALUES (?, ?, ?, ?, ?)", id, consent.timestamp(), consent.question(), consent.answer(), consent.noticeVersion());
        for (float[] v : faceVectors) {
            jdbc.update("INSERT INTO face_embedding (person_id, vektor, erstellt_am) VALUES (?, ?, ?)",
                    id, Vectors.toBytes(v), created);
        }
        return id;
    }

    public Optional<Person> find(long id) {
        return jdbc.query("SELECT id, name, rolle, erstellt_am FROM person WHERE id = ?",
                (rs, i) -> new Person(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)), id).stream().findFirst();
    }

    public List<PersonSummary> list() {
        return jdbc.query("""
                SELECT p.id, p.name, p.rolle, p.erstellt_am,
                       (SELECT COUNT(*) FROM face_embedding f WHERE f.person_id = p.id),
                       (SELECT COUNT(*) FROM memory m WHERE m.person_id = p.id),
                       (SELECT COUNT(*) FROM conversation c WHERE c.person_id = p.id),
                       (SELECT MIN(zeitpunkt) FROM consent k WHERE k.person_id = p.id)
                FROM person p ORDER BY p.name COLLATE NOCASE""",
                (rs, i) -> new PersonSummary(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getInt(5), rs.getInt(6), rs.getInt(7), rs.getString(8)));
    }

    public void update(long id, String name, String role) {
        jdbc.update("UPDATE person SET name = ?, rolle = ? WHERE id = ?", name, role, id);
    }

    /** Löscht die Person und – per CASCADE – Einwilligung, Gesichtsvektoren, Erinnerungen und Gespräche. */
    public boolean delete(long id) {
        return jdbc.update("DELETE FROM person WHERE id = ?", id) > 0;
    }

    public List<Consent> consents(long personId) {
        return jdbc.query("SELECT zeitpunkt, wortlaut_der_frage, antwort, version_des_hinweistexts FROM consent "
                + "WHERE person_id = ? ORDER BY zeitpunkt", (rs, i) -> new Consent(rs.getString(1), rs.getString(2),
                rs.getString(3), rs.getString(4)), personId);
    }

    // ---- Gesichtsvektoren ----------------------------------------------------------------

    public List<FaceVector> allFaceVectors() {
        return jdbc.query("SELECT person_id, vektor FROM face_embedding",
                (rs, i) -> new FaceVector(rs.getLong(1), Vectors.fromBytes(rs.getBytes(2))));
    }

    public int countFaceVectors(long personId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM face_embedding WHERE person_id = ?", Integer.class, personId);
        return n == null ? 0 : n;
    }

    // ---- Erinnerungen --------------------------------------------------------------------

    public long addMemory(long personId, String type, String text, float[] embedding) {
        var keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO memory (person_id, typ, text, text_embedding, erstellt_am) VALUES (?, ?, ?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, personId);
            ps.setString(2, type);
            ps.setString(3, text);
            ps.setBytes(4, embedding == null ? null : Vectors.toBytes(embedding));
            ps.setString(5, now());
            return ps;
        }, keys);
        return keys.getKey().longValue();
    }

    public List<Memory> memories(long personId) {
        return jdbc.query("SELECT id, person_id, typ, text, text_embedding, erstellt_am FROM memory "
                + "WHERE person_id = ? ORDER BY erstellt_am DESC", (rs, i) -> new Memory(rs.getLong(1), rs.getLong(2),
                rs.getString(3), rs.getString(4), Vectors.fromBytes(rs.getBytes(5)), rs.getString(6)), personId);
    }

    public Optional<Memory> memory(long id) {
        return jdbc.query("SELECT id, person_id, typ, text, text_embedding, erstellt_am FROM memory WHERE id = ?",
                (rs, i) -> new Memory(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                        Vectors.fromBytes(rs.getBytes(5)), rs.getString(6)), id).stream().findFirst();
    }

    public boolean deleteMemory(long id) {
        return jdbc.update("DELETE FROM memory WHERE id = ?", id) > 0;
    }

    public void setMemoryEmbedding(long id, float[] embedding) {
        jdbc.update("UPDATE memory SET text_embedding = ? WHERE id = ?", Vectors.toBytes(embedding), id);
    }

    // ---- Gespräche -----------------------------------------------------------------------

    public void addConversation(long personId, Instant start, Instant end, String summary) {
        jdbc.update("INSERT INTO conversation (person_id, start, ende, zusammenfassung) VALUES (?, ?, ?, ?)",
                personId, start.toString(), end.toString(), summary);
    }

    public List<Conversation> conversations(long personId) {
        return jdbc.query("SELECT id, start, ende, zusammenfassung FROM conversation WHERE person_id = ? ORDER BY start DESC",
                (rs, i) -> new Conversation(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)), personId);
    }

    // ---- Einstellungen (z. B. Admin-PIN) ---------------------------------------------------

    public Optional<String> setting(String key) {
        return jdbc.query("SELECT value FROM setting WHERE key = ?", (rs, i) -> rs.getString(1), key).stream().findFirst();
    }

    public void setSetting(String key, String value) {
        jdbc.update("INSERT INTO setting (key, value) VALUES (?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value",
                key, value);
    }
}
