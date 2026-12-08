package de.officecompanion.llm;

import de.officecompanion.config.OfficeCompanionProperties;
import de.officecompanion.face.Identity;
import java.time.Clock;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Baut die Nachrichten für das LLM: Systemprompt, die letzten Gesprächsrunden, die neue Äußerung.
 * (Profil und Erinnerungen der erkannten Person kommen in Schritt 4/5 dazu.)
 */
@Component
public class PromptBuilder {

    private static final DateTimeFormatter DATE_TIME =
            DateTimeFormatter.ofPattern("EEEE, d. MMMM yyyy, HH:mm 'Uhr'", Locale.GERMAN);

    private final OfficeCompanionProperties.Assistant assistant;
    private final Clock clock;

    @Autowired
    public PromptBuilder(OfficeCompanionProperties props) {
        this(props.assistant(), Clock.systemDefaultZone());
    }

    PromptBuilder(OfficeCompanionProperties.Assistant assistant, Clock clock) {
        this.assistant = assistant;
        this.clock = clock;
    }

    public List<ChatMessage> build(List<ChatMessage> history, String userText) {
        return build(history, userText, null);
    }

    /** @param person wer vor dem Terminal steht, oder null wenn unbekannt (Kamera aus) */
    public List<ChatMessage> build(List<ChatMessage> history, String userText, Identity person) {
        return build(history, userText, person, null, List.of());
    }

    /**
     * @param role     Rolle der bekannten Person (oder null)
     * @param memories die passendsten Erinnerungen zur Person (Vektorsuche)
     */
    public List<ChatMessage> build(List<ChatMessage> history, String userText, Identity person, String role,
                                   List<String> memories) {
        String system = assistant.systemPrompt()
                .replace("{name}", assistant.name())
                .replace("{datetime}", ZonedDateTime.now(clock).format(DATE_TIME));
        if (person != null && !person.known()) {
            system += "\nVor dir steht ein Gast, den du nicht kennst. Du kennst seinen Namen nicht und "
                    + "über Gäste wird nichts gespeichert. Wer möchte, dass du ihn wiedererkennst, kann "
                    + "\"Lern mich kennen\" sagen.";
        } else if (person != null) {
            String who = person.name() + (role == null || role.isBlank() ? "" : " (" + role + ")");
            var sb = new StringBuilder("\nVor dir steht ").append(who).append(". Sprich die Person mit Namen an, "
                    + "wenn es natürlich passt.");
            if (memories != null && !memories.isEmpty()) {
                sb.append("\nWas du über ").append(person.name()).append(" weißt (nur nutzen, wenn es zum Gespräch passt):");
                memories.forEach(m -> sb.append("\n- ").append(m));
            }
            sb.append("\nWenn ").append(person.name()).append(" dir etwas Wichtiges über sich erzählt oder dich bittet, "
                    + "dir etwas zu merken, speichere es mit dem Werkzeug merke_dir (kurz, in der dritten Person). "
                    + "Wenn du dich an etwas Früheres erinnern sollst, das oben nicht steht, nutze suche_erinnerung.");
            system += sb;
        }
        var messages = new ArrayList<ChatMessage>(history.size() + 2);
        messages.add(ChatMessage.system(system));
        messages.addAll(history);
        messages.add(ChatMessage.user(userText));
        return messages;
    }
}
