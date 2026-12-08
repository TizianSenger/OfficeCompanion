package de.officecompanion.llm;

import de.officecompanion.config.OfficeCompanionProperties;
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
        String system = assistant.systemPrompt()
                .replace("{name}", assistant.name())
                .replace("{datetime}", ZonedDateTime.now(clock).format(DATE_TIME));
        var messages = new ArrayList<ChatMessage>(history.size() + 2);
        messages.add(ChatMessage.system(system));
        messages.addAll(history);
        messages.add(ChatMessage.user(userText));
        return messages;
    }
}
