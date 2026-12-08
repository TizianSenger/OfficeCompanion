package de.officecompanion.face;

import de.officecompanion.db.PersonRepository;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Abgleich gegen die gespeicherten Gesichtsvektoren eingewilligter Personen – Brute-Force-Kosinus im
 * Speicher (es geht nur um wenige Personen). Nach Änderungen wird {@link #reload()} aufgerufen.
 */
@Component
public class DbKnownFaces implements KnownFaces {

    private record Entry(long personId, String name, float[] vector) {
    }

    private final PersonRepository persons;
    private volatile List<Entry> entries;

    public DbKnownFaces(PersonRepository persons) {
        this.persons = persons;
    }

    public synchronized void reload() {
        Map<Long, String> names = new HashMap<>();
        persons.list().forEach(p -> names.put(p.id(), p.name()));
        List<Entry> loaded = new ArrayList<>();
        for (PersonRepository.FaceVector v : persons.allFaceVectors()) {
            String name = names.get(v.personId());
            if (name != null) {
                loaded.add(new Entry(v.personId(), name, v.vector()));
            }
        }
        entries = List.copyOf(loaded);
    }

    @Override
    public Optional<Identity> match(float[] embedding, float threshold) {
        List<Entry> current = entries;
        if (current == null) {
            reload();
            current = entries;
        }
        Entry best = null;
        float bestSim = threshold;
        for (Entry e : current) {
            float sim = ArcFaceEmbedder.cosine(embedding, e.vector());
            if (sim >= bestSim) {
                bestSim = sim;
                best = e;
            }
        }
        return best == null ? Optional.empty() : Optional.of(new Identity(true, best.personId(), best.name(), bestSim));
    }

    public int size() {
        List<Entry> current = entries;
        return current == null ? 0 : current.size();
    }
}
