package de.officecompanion.dialog;

import de.officecompanion.db.PersonRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Zugriff des Gesprächs auf die gespeicherten Daten eingewilligter Personen. */
public interface PersonalData {

    Optional<PersonRepository.Person> person(long id);

    /** Speichert Person, Einwilligung und Gesichtsvektoren; danach wird die Person erkannt. */
    long enroll(String name, String role, PersonRepository.Consent consent, List<float[]> faceVectors);

    /** Texte der passendsten Erinnerungen zur Anfrage. */
    List<String> relevantMemories(long personId, String query);

    long remember(long personId, String type, String text);

    List<String> searchMemories(long personId, String query);

    boolean deleteMemory(long personId, long memoryId);

    /** Löscht Profil, Gesichtsvektoren, Erinnerungen, Gespräche und Einwilligung. */
    boolean forget(long personId);

    void saveConversation(long personId, Instant start, Instant end, String summary);

    /** Alles Gespeicherte zur Person (für "Was weißt du über mich?"). */
    Overview overview(long personId);

    record Overview(PersonRepository.Person person, PersonRepository.Consent consent, int faceVectors,
                    List<PersonRepository.Memory> memories, int conversations) {
    }
}
