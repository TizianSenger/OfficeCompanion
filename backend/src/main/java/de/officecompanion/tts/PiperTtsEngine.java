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

/** Piper-HTTP-Server (piper-tts, {@code POST /synthesize}). */
public class PiperTtsEngine implements TtsEngine {

    private final HttpClient http;
    private final ObjectMapper mapper;
    private final OfficeCompanionProperties.Tts.Piper config;

    public PiperTtsEngine(HttpClient http, ObjectMapper mapper, OfficeCompanionProperties.Tts.Piper config) {
        this.http = http;
        this.mapper = mapper;
        this.config = config;
    }

    @Override
    public String name() {
        return "Piper · " + config.voice();
    }

    @Override
    public void warmUp() throws IOException, InterruptedException {
        synthesizeWav("Hallo.");
    }

    @Override
    public byte[] synthesizeWav(String text) throws IOException, InterruptedException {
        String json = mapper.writeValueAsString(Map.of("text", text, "length_scale", config.lengthScale()));
        var request = HttpRequest.newBuilder(config.baseUrl().resolve("/synthesize"))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                .build();
        HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) {
            throw new IOException("Piper antwortet mit HTTP " + response.statusCode());
        }
        return response.body();
    }
}
