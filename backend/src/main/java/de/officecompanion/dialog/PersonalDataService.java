package de.officecompanion.dialog;

import de.officecompanion.db.PersonRepository;
import de.officecompanion.face.DbKnownFaces;
import de.officecompanion.memory.MemoryService;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;

@Service
public class PersonalDataService implements PersonalData {

    private final PersonRepository persons;
    private final MemoryService memory;
    private final DbKnownFaces knownFaces;

    public PersonalDataService(PersonRepository persons, MemoryService memory, DbKnownFaces knownFaces) {
        this.persons = persons;
        this.memory = memory;
        this.knownFaces = knownFaces;
    }

    @Override
    public Optional<PersonRepository.Person> person(long id) {
        return persons.find(id);
    }

    @Override
    public long enroll(String name, String role, PersonRepository.Consent consent, List<float[]> faceVectors) {
        long id = persons.createWithConsent(name, role, consent, faceVectors);
        knownFaces.reload();
        return id;
    }

    @Override
    public List<String> relevantMemories(long personId, String query) {
        return memory.relevant(personId, query).stream().map(h -> h.memory().text()).toList();
    }

    @Override
    public long remember(long personId, String type, String text) {
        return memory.remember(personId, type, text);
    }

    @Override
    public List<String> searchMemories(long personId, String query) {
        return memory.search(personId, query, 5).stream()
                .filter(h -> h.score() > 0.3f || h.score() == 0f)
                .map(h -> h.memory().text()).toList();
    }

    @Override
    public boolean deleteMemory(long personId, long memoryId) {
        return memory.delete(personId, memoryId);
    }

    @Override
    public boolean forget(long personId) {
        boolean deleted = persons.delete(personId);
        knownFaces.reload();
        return deleted;
    }

    @Override
    public void saveConversation(long personId, Instant start, Instant end, String summary) {
        if (persons.find(personId).isEmpty()) {
            return; // inzwischen gelöscht
        }
        persons.addConversation(personId, start, end, summary);
        if (summary != null && !summary.isBlank()) {
            memory.remember(personId, MemoryService.SUMMARY, summary);
        }
    }

    @Override
    public Overview overview(long personId) {
        var person = persons.find(personId).orElseThrow();
        var consents = persons.consents(personId);
        return new Overview(person, consents.isEmpty() ? null : consents.getFirst(), persons.countFaceVectors(personId),
                persons.memories(personId), persons.conversations(personId).size());
    }
}
