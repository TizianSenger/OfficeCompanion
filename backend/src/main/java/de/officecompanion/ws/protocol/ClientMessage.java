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
        @JsonSubTypes.Type(value = ClientMessage.Camera.class, name = "camera"),
        @JsonSubTypes.Type(value = ClientMessage.EnrollmentStart.class, name = "enrollment_start"),
        @JsonSubTypes.Type(value = ClientMessage.EnrollmentConsent.class, name = "enrollment_consent"),
        @JsonSubTypes.Type(value = ClientMessage.EnrollmentCancel.class, name = "enrollment_cancel"),
        @JsonSubTypes.Type(value = ClientMessage.MyDataRequest.class, name = "my_data_request"),
        @JsonSubTypes.Type(value = ClientMessage.DeleteMyMemory.class, name = "delete_my_memory"),
        @JsonSubTypes.Type(value = ClientMessage.ForgetMe.class, name = "forget_me"),
        @JsonSubTypes.Type(value = ClientMessage.WebFetchResult.class, name = "web_fetch_result")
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

    /** Taste "Lern mich kennen". */
    record EnrollmentStart() implements ClientMessage {
    }

    /** Ja/Nein-Taste bei der Einwilligung. */
    record EnrollmentConsent(boolean yes) implements ClientMessage {
    }

    record EnrollmentCancel() implements ClientMessage {
    }

    /** "Meine Daten" anzeigen (nur für die gerade erkannte Person). */
    record MyDataRequest() implements ClientMessage {
    }

    /** Eigene Erinnerung löschen (nur für die gerade erkannte Person). */
    record DeleteMyMemory(long id) implements ClientMessage {
    }

    /** Taste "Vergiss mich" – startet dieselbe Rückfrage wie der Sprachbefehl. */
    record ForgetMe() implements ClientMessage {
    }

    /** Antwort der App auf {@code web_fetch}: HTTP-Status und Text, oder ein Fehler. */
    record WebFetchResult(String id, int status, String body, String error) implements ClientMessage {
    }
}
