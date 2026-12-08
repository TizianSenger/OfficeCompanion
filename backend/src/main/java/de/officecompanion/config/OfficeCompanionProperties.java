package de.officecompanion.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Gesamte Konfiguration. Standardwerte stehen in application.yml, überschreiben lassen sie
 * sich in {@code <home>/config.json}.
 */
@Validated
@ConfigurationProperties(prefix = "officecompanion")
public record OfficeCompanionProperties(
        @NotBlank String home,
        @Valid @NotNull Llm llm,
        @Valid @NotNull Stt stt,
        @Valid @NotNull Tts tts,
        @Valid @NotNull Conversation conversation,
        @Valid @NotNull Assistant assistant,
        @Valid @NotNull Face face,
        @Valid @NotNull Memory memory,
        @Valid @NotNull Weather weather) {

    /**
     * Wetter-Werkzeug (Open-Meteo).
     *
     * @param enabled  dem Assistenten das Werkzeug get_weather anbieten
     * @param location Standardort, wenn niemand einen Ort nennt (z. B. "Hamburg, Germany")
     */
    public record Weather(boolean enabled, String location) {
    }

    public Path dataDir() {
        return homeDir().resolve("data");
    }

    /**
     * Persönliches Gedächtnis (nur für Personen mit Einwilligung).
     *
     * @param embeddingModel Modell für Text-Embeddings (über den LLM-Server)
     * @param topK           so viele passende Erinnerungen kommen in den Prompt
     * @param summarize      Gespräche am Ende zusammenfassen und speichern
     */
    public record Memory(@NotBlank String embeddingModel, @Positive int topK, boolean summarize) {
    }

    public Path homeDir() {
        return Path.of(home).toAbsolutePath().normalize();
    }

    public Path toolsDir() {
        return homeDir().resolve("tools");
    }

    public Path modelsDir() {
        return homeDir().resolve("models");
    }

    public record Llm(
            @NotBlank String provider,
            @NotNull URI baseUrl,
            @NotBlank String model,
            String apiKey,
            @Positive int contextSize,
            String keepAlive,
            double temperature,
            @Positive int maxTokens,
            boolean disableThinking,
            @NotNull Duration requestTimeout,
            Map<String, Object> extraBody) {
    }

    public record Stt(
            @NotNull URI baseUrl,
            boolean manageProcess,
            @NotBlank String modelFile,
            @NotBlank String language,
            @Positive int threads,
            @NotNull Duration startTimeout) {
    }

    public record Tts(@NotBlank String engine, @Valid @NotNull Piper piper, @Valid @NotNull Kokoro kokoro) {

        public record Piper(
                @NotNull URI baseUrl,
                boolean manageProcess,
                @NotBlank String voice,
                double lengthScale,
                @NotNull Duration startTimeout) {
        }

        public record Kokoro(@NotNull URI baseUrl, String model, String voice, double speed) {
        }
    }

    public record Conversation(@Positive int maxHistoryTurns, @NotNull Duration idleTimeout) {
    }

    public record Assistant(@NotBlank String name, @NotBlank String systemPrompt) {
    }

    /**
     * Gesichtserkennung.
     *
     * @param landmarkFile      optional: Gesichtsnetz-Modell (MediaPipe Face Mesh, 478 Punkte) für die Anzeige (leer = nur 5 Punkte)
     * @param detectorSize      Eingabegröße des Detektors (Vielfaches von 32); 480 findet auch Personen weiter hinten
     * @param matchThreshold    ab dieser Kosinus-Ähnlichkeit gilt ein Gesicht als bekannte Person
     * @param minFaceSize       kleinere Gesichter (Pixel, im Kamerabild) werden ignoriert – Leute weiter hinten im Raum
     * @param reidentifyEvery   wie oft das Hauptgesicht erneut abgeglichen wird
     * @param arriveAfter       so lange ununterbrochen im Bild, bis jemand als anwesend gilt (nicht nur vorbeigelaufen)
     * @param leaveTimeout      so lange ohne Gesicht, bis die Person als gegangen gilt (Gesprächsende)
     */
    public record Face(
            boolean enabled,
            @NotBlank String detectorFile,
            @NotBlank String recognizerFile,
            String landmarkFile,
            @Positive int detectorSize,
            float detectionThreshold,
            float matchThreshold,
            @Positive int minFaceSize,
            @NotNull Duration reidentifyEvery,
            @NotNull Duration arriveAfter,
            @NotNull Duration leaveTimeout,
            boolean greetGuests,
            @NotBlank String guestGreeting,
            @NotNull Duration greetCooldown,
            int threads) {
    }
}
