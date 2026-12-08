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
        @Valid @NotNull Assistant assistant) {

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
}
