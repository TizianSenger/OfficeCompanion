package de.officecompanion.llm;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.officecompanion.config.OfficeCompanionProperties;
import java.net.http.HttpClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class LlmConfig {

    /** Wählt die Anbindung per Konfiguration ({@code officecompanion.llm.provider}). */
    @Bean
    public LlmClient llmClient(HttpClient http, ObjectMapper mapper, OfficeCompanionProperties props) {
        var llm = props.llm();
        return switch (llm.provider().toLowerCase()) {
            case "ollama" -> new OllamaLlmClient(http, mapper, llm);
            case "openai" -> new OpenAiLlmClient(http, mapper, llm);
            default -> throw new IllegalStateException("Unbekannter LLM-Provider: " + llm.provider()
                    + " (erlaubt: ollama, openai)");
        };
    }
}
