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
            DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy, h:mm a", Locale.ENGLISH);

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
            system += "\nYou are talking to a guest you don't know. You don't know their name and "
                    + "nothing is stored about guests. Anyone who wants you to recognize them can say "
                    + "\"Get to know me\".";
        } else if (person != null) {
            String who = person.name() + (role == null || role.isBlank() ? "" : " (" + role + ")");
            var sb = new StringBuilder("\nYou are talking to ").append(who).append(". Address them by name "
                    + "when it feels natural.");
            if (memories != null && !memories.isEmpty()) {
                sb.append("\nWhat you know about ").append(person.name()).append(" (only use it when it fits the conversation):");
                memories.forEach(m -> sb.append("\n- ").append(m));
            }
            sb.append("\nWhen ").append(person.name()).append(" tells you something important about themselves or asks you "
                    + "to remember something, store it with the tool merke_dir (short, in the third person). "
                    + "If you need to recall something from earlier that is not listed above, use suche_erinnerung.");
            system += sb;
        }
        var messages = new ArrayList<ChatMessage>(history.size() + 2);
        messages.add(ChatMessage.system(system));
        messages.addAll(history);
        messages.add(ChatMessage.user(userText));
        return messages;
    }
}
