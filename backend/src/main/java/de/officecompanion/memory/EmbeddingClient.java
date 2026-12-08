package de.officecompanion.memory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.officecompanion.config.OfficeCompanionProperties;
import de.officecompanion.llm.OpenAiEndpoints;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Text-Embeddings über den lokalen LLM-Server (Standard: bge-m3 in Ollama;
 * bei provider=openai über {@code /v1/embeddings}).
 */
@Component
public class EmbeddingClient {

    private final HttpClient http;
    private final ObjectMapper mapper;
    private final OfficeCompanionProperties props;

    public EmbeddingClient(HttpClient http, ObjectMapper mapper, OfficeCompanionProperties props) {
        this.http = http;
        this.mapper = mapper;
        this.props = props;
    }

    public float[] embed(String text) throws IOException, InterruptedException {
        var llm = props.llm();
        String model = props.memory().embeddingModel();
        boolean ollama = "ollama".equalsIgnoreCase(llm.provider());
        URI uri = ollama ? llm.baseUrl().resolve("/api/embed") : OpenAiEndpoints.resolve(llm.baseUrl(), "embeddings");
        String body = mapper.writeValueAsString(ollama ? Map.of("model", model, "input", text, "keep_alive", "30m")
                : Map.of("model", model, "input", text));
        var builder = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(60))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        if (!ollama && llm.apiKey() != null && !llm.apiKey().isBlank()) {
            builder.header("Authorization", "Bearer " + llm.apiKey());
        }
        HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException("Embedding model " + model + ": HTTP " + response.statusCode() + " " + response.body());
        }
        JsonNode root = mapper.readTree(response.body());
        JsonNode vector = ollama ? root.path("embeddings").path(0) : root.path("data").path(0).path("embedding");
        if (!vector.isArray() || vector.isEmpty()) {
            throw new IOException("Empty answer from embedding model " + model);
        }
        float[] out = new float[vector.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = (float) vector.get(i).asDouble();
        }
        return out;
    }
}
