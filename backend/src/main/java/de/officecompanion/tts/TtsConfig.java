package de.officecompanion.tts;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.officecompanion.config.OfficeCompanionProperties;
import java.net.http.HttpClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class TtsConfig {

    /** Wählt die Sprachausgabe per Konfiguration ({@code officecompanion.tts.engine}). */
    @Bean
    public TtsEngine ttsEngine(HttpClient http, ObjectMapper mapper, OfficeCompanionProperties props) {
        var tts = props.tts();
        return switch (tts.engine().toLowerCase()) {
            case "piper" -> new PiperTtsEngine(http, mapper, tts.piper());
            case "kokoro" -> new KokoroTtsEngine(http, mapper, tts.kokoro());
            default -> throw new IllegalStateException("Unbekannte TTS-Engine: " + tts.engine() + " (erlaubt: piper, kokoro)");
        };
    }
}
