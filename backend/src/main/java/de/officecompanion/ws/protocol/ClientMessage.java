package de.officecompanion.ws.protocol;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

/** Nachrichten vom Frontend an das Backend (JSON, Feld "type"). */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = ClientMessage.Hello.class, name = "hello"),
        @JsonSubTypes.Type(value = ClientMessage.Ping.class, name = "ping"),
        @JsonSubTypes.Type(value = ClientMessage.UserText.class, name = "user_text"),
        @JsonSubTypes.Type(value = ClientMessage.SpeechStart.class, name = "speech_start"),
        @JsonSubTypes.Type(value = ClientMessage.PlaybackDone.class, name = "playback_done"),
        @JsonSubTypes.Type(value = ClientMessage.Cancel.class, name = "cancel"),
        @JsonSubTypes.Type(value = ClientMessage.ResetConversation.class, name = "reset_conversation"),
        @JsonSubTypes.Type(value = ClientMessage.Camera.class, name = "camera")
})
public sealed interface ClientMessage {

    /** Erste Nachricht nach dem Verbindungsaufbau. */
    record Hello(String clientVersion) implements ClientMessage {
    }

    /** Verbindungstest / Latenzmessung. */
    record Ping(long ts) implements ClientMessage {
    }

    /** Getippter Text – läuft durch dieselbe Kette wie Sprache, nur ohne STT. */
    record UserText(String text) implements ClientMessage {
    }

    /** Die VAD hat sicher Sprache erkannt: laufende Antwort abbrechen (Unterbrechen). */
    record SpeechStart() implements ClientMessage {
    }

    /** Das Frontend hat alles Audio der Runde abgespielt. */
    record PlaybackDone(int turnId) implements ClientMessage {
    }

    /** Laufende Antwort abbrechen (Stopp-Taste). */
    record Cancel() implements ClientMessage {
    }

    /** Gesprächsverlauf verwerfen. */
    record ResetConversation() implements ClientMessage {
    }

    /** Kamera ein- oder ausgeschaltet. */
    record Camera(boolean on) implements ClientMessage {
    }
}
