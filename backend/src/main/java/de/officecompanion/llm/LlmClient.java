package de.officecompanion.llm;

import java.util.List;
import java.util.function.Consumer;

/** Lokales Sprachmodell mit gestreamter Antwort. */
public interface LlmClient {

    /** Ergebnis einer Anfrage: Text und ggf. Werkzeugaufrufe. */
    record Result(String text, List<ToolCall> toolCalls) {
        public boolean hasToolCalls() {
            return toolCalls != null && !toolCalls.isEmpty();
        }
    }

    /** Prüft, ob Server und Modell da sind, und lädt das Modell in den Speicher. */
    void warmUp() throws Exception;

    /**
     * Streamt die Antwort; blockiert bis zum Ende oder Abbruch.
     *
     * @param onDelta erhält jedes neue Textstück
     * @return die vollständige Antwort (bei Abbruch das bis dahin Erzeugte)
     */
    String streamChat(List<ChatMessage> messages, Consumer<String> onDelta, CancelToken cancel) throws Exception;

    /** Wie {@link #streamChat}, aber mit Werkzeugen. Standard: ohne Werkzeugunterstützung. */
    default Result chat(List<ChatMessage> messages, List<ToolSpec> tools, Consumer<String> onDelta, CancelToken cancel)
            throws Exception {
        return new Result(streamChat(messages, onDelta, cancel), List.of());
    }
}
