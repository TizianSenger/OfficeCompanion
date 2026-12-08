package de.officecompanion.dialog;

import de.officecompanion.db.PersonRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/** Speicher im Arbeitsspeicher für Gesprächstests. */
class FakePersonalData implements PersonalData {

    record Enrolled(long id, String name, String role, PersonRepository.Consent consent, List<float[]> vectors) {
    }

    record SavedConversation(long personId, String summary) {
    }

    final Map<Long, PersonRepository.Person> persons = new ConcurrentHashMap<>();
    final List<Enrolled> enrolled = new CopyOnWriteArrayList<>();
    final List<PersonRepository.Memory> memories = new CopyOnWriteArrayList<>();
    final List<Long> forgotten = new CopyOnWriteArrayList<>();
    final List<SavedConversation> conversations = new CopyOnWriteArrayList<>();
    private final AtomicLong ids = new AtomicLong(100);

    long addPerson(String name, String role) {
        long id = ids.incrementAndGet();
        persons.put(id, new PersonRepository.Person(id, name, role, Instant.now().toString()));
        return id;
    }

    @Override
    public Optional<PersonRepository.Person> person(long id) {
        return Optional.ofNullable(persons.get(id));
    }

    @Override
    public long enroll(String name, String role, PersonRepository.Consent consent, List<float[]> faceVectors) {
        long id = addPerson(name, role);
        List<float[]> copy = new ArrayList<>();
        faceVectors.forEach(v -> copy.add(v.clone()));
        enrolled.add(new Enrolled(id, name, role, consent, copy));
        return id;
    }

    @Override
    public List<String> relevantMemories(long personId, String query) {
        return memories.stream().filter(m -> m.personId() == personId).map(PersonRepository.Memory::text).toList();
    }

    @Override
    public long remember(long personId, String type, String text) {
        long id = ids.incrementAndGet();
        memories.add(new PersonRepository.Memory(id, personId, type, text, null, Instant.now().toString()));
        return id;
    }

    @Override
    public List<String> searchMemories(long personId, String query) {
        return relevantMemories(personId, query);
    }

    @Override
    public boolean deleteMemory(long personId, long memoryId) {
        return memories.removeIf(m -> m.id() == memoryId && m.personId() == personId);
    }

    @Override
    public boolean forget(long personId) {
        forgotten.add(personId);
        memories.removeIf(m -> m.personId() == personId);
        return persons.remove(personId) != null;
    }

    @Override
    public void saveConversation(long personId, Instant start, Instant end, String summary) {
        conversations.add(new SavedConversation(personId, summary));
    }

    @Override
    public Overview overview(long personId) {
        return new Overview(persons.get(personId),
                new PersonRepository.Consent(Instant.parse("2026-12-01T10:00:00Z").toString(), "Frage", "Ja", "1"), 8,
                memories.stream().filter(m -> m.personId() == personId).toList(), 2);
    }
}
