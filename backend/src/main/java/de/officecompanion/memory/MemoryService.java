package de.officecompanion.memory;

import de.officecompanion.config.OfficeCompanionProperties;
import de.officecompanion.db.PersonRepository;
import de.officecompanion.db.Vectors;
import java.util.Comparator;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Wissen pro Person (nur für Personen mit Einwilligung): speichern, per Vektorsuche abrufen, löschen.
 * Suche ist Brute-Force-Kosinus über die Erinnerungen der Person.
 */
@Service
public class MemoryService {

    public static final String FACT = "fakt";
    public static final String NOTE = "notiz";
    public static final String SUMMARY = "gespraechszusammenfassung";

    public record Hit(PersonRepository.Memory memory, float score) {
    }

    private static final Logger log = LoggerFactory.getLogger(MemoryService.class);

    private final PersonRepository persons;
    private final EmbeddingClient embeddings;
    private final OfficeCompanionProperties props;

    public MemoryService(PersonRepository persons, EmbeddingClient embeddings, OfficeCompanionProperties props) {
        this.persons = persons;
        this.embeddings = embeddings;
        this.props = props;
    }

    /** Speichert eine Erinnerung. Ist das Embedding-Modell nicht erreichbar, wird ohne Vektor gespeichert. */
    public long remember(long personId, String type, String text) {
        float[] vector = null;
        try {
            vector = embeddings.embed(text);
        } catch (Exception e) {
            log.warn("Embedding fehlgeschlagen, Erinnerung ohne Vektor gespeichert: {}", e.getMessage());
        }
        return persons.addMemory(personId, type, text.strip(), vector);
    }

    /** Die passendsten Erinnerungen zu einer Anfrage (ohne Embedding-Modell: die neuesten). */
    public List<Hit> search(long personId, String query, int k) {
        List<PersonRepository.Memory> all = persons.memories(personId);
        if (all.isEmpty()) {
            return List.of();
        }
        float[] q;
        try {
            q = embeddings.embed(query);
        } catch (Exception e) {
            log.warn("Embedding der Anfrage fehlgeschlagen, nehme neueste Erinnerungen: {}", e.getMessage());
            return all.stream().limit(k).map(m -> new Hit(m, 0f)).toList();
        }
        for (PersonRepository.Memory m : all) {
            if (m.embedding() == null) {
                backfill(m);
            }
        }
        return persons.memories(personId).stream()
                .map(m -> new Hit(m, m.embedding() == null ? 0f : Vectors.cosine(q, m.embedding())))
                .sorted(Comparator.comparingDouble(Hit::score).reversed())
                .limit(k)
                .toList();
    }

    public List<Hit> relevant(long personId, String query) {
        return search(personId, query, props.memory().topK());
    }

    private void backfill(PersonRepository.Memory m) {
        try {
            persons.setMemoryEmbedding(m.id(), embeddings.embed(m.text()));
        } catch (Exception ignored) {
            // später erneut
        }
    }

    public List<PersonRepository.Memory> all(long personId) {
        return persons.memories(personId);
    }

    /** Löscht eine Erinnerung – nur wenn sie zu dieser Person gehört. */
    public boolean delete(long personId, long memoryId) {
        return persons.memory(memoryId).filter(m -> m.personId() == personId)
                .map(m -> persons.deleteMemory(memoryId)).orElse(false);
    }
}
