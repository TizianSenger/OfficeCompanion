package de.officecompanion.ws.protocol;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import de.officecompanion.dialog.Activity;
import de.officecompanion.dialog.DialogState;
import de.officecompanion.process.ServiceStatus;
import java.util.List;

/** Nachrichten vom Backend an das Frontend (JSON, Feld "type"). */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = ServerMessage.Welcome.class, name = "welcome"),
        @JsonSubTypes.Type(value = ServerMessage.Pong.class, name = "pong"),
        @JsonSubTypes.Type(value = ServerMessage.Status.class, name = "status"),
        @JsonSubTypes.Type(value = ServerMessage.Services.class, name = "services"),
        @JsonSubTypes.Type(value = ServerMessage.Transcript.class, name = "transcript"),
        @JsonSubTypes.Type(value = ServerMessage.AssistantText.class, name = "assistant_text"),
        @JsonSubTypes.Type(value = ServerMessage.TtsEnd.class, name = "tts_end"),
        @JsonSubTypes.Type(value = ServerMessage.StopAudio.class, name = "stop_audio"),
        @JsonSubTypes.Type(value = ServerMessage.Metrics.class, name = "metrics"),
        @JsonSubTypes.Type(value = ServerMessage.Faces.class, name = "faces"),
        @JsonSubTypes.Type(value = ServerMessage.Presence.class, name = "presence"),
        @JsonSubTypes.Type(value = ServerMessage.Enrollment.class, name = "enrollment"),
        @JsonSubTypes.Type(value = ServerMessage.MyData.class, name = "my_data"),
        @JsonSubTypes.Type(value = ServerMessage.Notice.class, name = "notice"),
        @JsonSubTypes.Type(value = ServerMessage.Error.class, name = "error"),
        @JsonSubTypes.Type(value = ServerMessage.WebFetch.class, name = "web_fetch"),
        @JsonSubTypes.Type(value = ServerMessage.Stage.class, name = "stage"),
        @JsonSubTypes.Type(value = ServerMessage.StageClear.class, name = "stage_clear"),
        @JsonSubTypes.Type(value = ServerMessage.Demo.class, name = "demo"),
        @JsonSubTypes.Type(value = ServerMessage.DemoSpeech.class, name = "demo_speech")
})
public sealed interface ServerMessage {

    record Welcome(String sessionId, String serverVersion) implements ServerMessage {
    }

    record Pong(long ts) implements ServerMessage {
    }

    /** Zustand der Dialog-Zustandsmaschine und aktuelle Tätigkeit für die UI. */
    record Status(DialogState dialogState, Activity activity) implements ServerMessage {
    }

    /** Zustand der lokalen Dienste (LLM, STT, TTS). */
    record Services(List<ServiceStatus> services) implements ServerMessage {
    }

    /** Erkannter Text der Person. Ersetzt den Text einer abgebrochenen Runde, wenn er ihn enthält. */
    record Transcript(int turnId, String text) implements ServerMessage {
    }

    /**
     * Antworttext des Assistenten: {@code done=false} ist ein neues Teilstück,
     * {@code done=true} enthält die vollständige Antwort.
     */
    record AssistantText(int turnId, String text, boolean done) implements ServerMessage {
    }

    /** Für diese Runde kommt kein weiteres Audio mehr. */
    record TtsEnd(int turnId) implements ServerMessage {
    }

    /** Runde abgebrochen: Wiedergabe sofort stoppen, ausstehendes Audio verwerfen. */
    record StopAudio(int turnId) implements ServerMessage {
    }

    /** Latenzen einer Runde in Millisekunden (ab Eingang der Äußerung im Backend). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Metrics(int turnId, Long sttMs, Long llmFirstTokenMs, Long firstAudioMs, Long totalMs)
            implements ServerMessage {
    }

    /**
     * Gesichter im zuletzt ausgewerteten Kamerabild (Koordinaten relativ, 0..1) und die Rechenzeit.
     * Das erste Gesicht ist das Hauptgesicht.
     */
    record Faces(List<FaceBox> faces, long ms) implements ServerMessage {
    }

    /**
     * Ein Gesicht: Box und 5 Landmarken (Augen, Nase, Mundwinkel als x0, y0, x1, y1 …), relativ 0..1;
     * {@code track} bleibt für dasselbe Gesicht über die Bilder gleich (für weiche Bewegung im Frontend).
     */
    record FaceBox(int track, float x, float y, float w, float h, float[] landmarks, float[] mesh, float score, String label,
                   boolean known, float similarity) {
    }

    /** Steht jemand vor dem Terminal? (Nur der aktuelle Zustand, keine Historie.) */
    record Presence(boolean present, String label, boolean known) implements ServerMessage {
    }

    /**
     * Stand des Kennenlernens.
     *
     * @param stage       consent, name, confirm_name, role, capture, done, aborted
     * @param instruction Anweisung während der Aufnahme ("leicht nach links …")
     * @param notice      Hinweistext (nur in der Phase consent)
     */
    record Enrollment(String stage, String instruction, int progress, int total, String notice, String name, String role)
            implements ServerMessage {
    }

    /** Alles, was über die anwesende Person gespeichert ist ("Was weißt du über mich?"). */
    record MyData(long personId, String name, String role, String createdAt, String consentAt, String noticeVersion,
                  int faceVectors, List<MemoryItem> memories, int conversations) implements ServerMessage {
    }

    record MemoryItem(long id, String type, String text, String createdAt) {
    }

    /** Hinweis im Verlauf, z. B. "Gemerkt: …" (Transparenz, was gespeichert wird). */
    record Notice(String text) implements ServerMessage {
    }

    record Error(String message) implements ServerMessage {
    }

    /** Auftrag an die App: diese Adresse abrufen (über das Netzwerk von Electron, das den Firmen-Proxy kann). */
    record WebFetch(String id, String url) implements ServerMessage {
    }

    /** Karte für die Bühne neben der KI (Diagramm/Tabelle, Wetter …), gehört zur Antwort {@code turnId}. */
    record Stage(int turnId, String id, de.officecompanion.stage.StageCard card) implements ServerMessage {
    }

    /** Gespräch vorbei: Bühne leeren. */
    record StageClear() implements ServerMessage {
    }

    /** Demo-Modus: was gerade gezeigt wird (Beschriftung über der Bühne). */
    record Demo(String caption) implements ServerMessage {
    }

    /**
     * Demo-Modus: die simulierte Person spricht. {@code audio} ist eine WAV-Datei (Base64), die die App mit
     * {@code rate} abspielt; dieselbe Aufnahme geht danach durch die echte Spracherkennung.
     */
    record DemoSpeech(String text, String audio, float rate) implements ServerMessage {
    }
}
