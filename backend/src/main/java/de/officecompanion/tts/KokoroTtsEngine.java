package de.officecompanion.tts;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.officecompanion.config.OfficeCompanionProperties;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

/**
 * Kokoro über einen OpenAI-kompatiblen Sprach-Endpunkt ({@code POST /v1/audio/speech}),
 * z. B. Kokoro-FastAPI. Der Server wird nicht vom Backend gestartet.
 *
 * <p>Hinweis: Kokoro hat (Stand heute) keine deutsche Stimme; für Deutsch ist Piper die Standardwahl.
 */
public class KokoroTtsEngine implements TtsEngine {

    private final HttpClient http;
    private final ObjectMapper mapper;
    private final OfficeCompanionProperties.Tts.Kokoro config;

    public KokoroTtsEngine(HttpClient http, ObjectMapper mapper, OfficeCompanionProperties.Tts.Kokoro config) {
        this.http = http;
        this.mapper = mapper;
        this.config = config;
    }

    @Override
    public String name() {
        return "Kokoro · " + config.voice();
    }

    @Override
    public void warmUp() throws IOException, InterruptedException {
        synthesizeWav("Hallo.");
    }

    @Override
    public byte[] synthesizeWav(String text) throws IOException, InterruptedException {
        String json = mapper.writeValueAsString(Map.of(
                "model", config.model(), "input", text, "voice", config.voice(),
                "response_format", "wav", "speed", config.speed()));
        var request = HttpRequest.newBuilder(config.baseUrl().resolve("/v1/audio/speech"))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                .build();
        HttpResponse<byte[]> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (IOException e) {
            throw new IOException("Kokoro-Server unter " + config.baseUrl() + " nicht erreichbar", e);
        }
        if (response.statusCode() != 200) {
            throw new IOException("Kokoro antwortet mit HTTP " + response.statusCode());
        }
        return response.body();
    }
}
