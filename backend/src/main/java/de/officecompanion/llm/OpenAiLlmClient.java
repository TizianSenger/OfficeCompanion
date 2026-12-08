package de.officecompanion.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.officecompanion.config.OfficeCompanionProperties;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Iterator;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

/** OpenAI-kompatibler Server (llama.cpp-Server, LM Studio, vLLM …) über {@code /v1/chat/completions}. */
public class OpenAiLlmClient implements LlmClient {

    private final HttpClient http;
    private final ObjectMapper mapper;
    private final OfficeCompanionProperties.Llm config;

    public OpenAiLlmClient(HttpClient http, ObjectMapper mapper, OfficeCompanionProperties.Llm config) {
        this.http = http;
        this.mapper = mapper;
        this.config = config;
    }

    @Override
    public void warmUp() throws IOException, InterruptedException {
        ObjectNode body = baseRequest(List.of(ChatMessage.user("Hallo")), false);
        body.put("max_tokens", 1);
        HttpResponse<String> response;
        try {
            response = http.send(post(body, Duration.ofMinutes(5)), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new IOException("LLM-Server unter " + config.baseUrl() + " nicht erreichbar", e);
        }
        if (response.statusCode() != 200) {
            throw new IOException("LLM-Server antwortet mit HTTP " + response.statusCode() + ": " + response.body());
        }
    }

    @Override
    public String streamChat(List<ChatMessage> messages, Consumer<String> onDelta, CancelToken cancel)
            throws IOException, InterruptedException {
        HttpResponse<Stream<String>> response = http.send(post(baseRequest(messages, true), config.requestTimeout()),
                HttpResponse.BodyHandlers.ofLines());
        var full = new StringBuilder();
        try (Stream<String> lines = response.body()) {
            cancel.onCancel(lines::close);
            if (response.statusCode() != 200) {
                throw new IOException("LLM-Server antwortet mit HTTP " + response.statusCode() + ": "
                        + String.join(" ", lines.limit(5).toList()));
            }
            Iterator<String> it = lines.iterator();
            while (!cancel.isCancelled() && it.hasNext()) {
                String line = it.next();
                if (!line.startsWith("data:")) {
                    continue;
                }
                String data = line.substring(5).strip();
                if (data.equals("[DONE]")) {
                    break;
                }
                JsonNode chunk = mapper.readTree(data);
                String delta = chunk.path("choices").path(0).path("delta").path("content").asText("");
                if (!delta.isEmpty()) {
                    full.append(delta);
                    onDelta.accept(delta);
                }
            }
        } catch (IOException | RuntimeException e) {
            if (!cancel.isCancelled()) {
                throw e;
            }
        }
        return full.toString();
    }

    private ObjectNode baseRequest(List<ChatMessage> messages, boolean stream) {
        ObjectNode body = mapper.createObjectNode();
        body.put("model", config.model());
        body.set("messages", mapper.valueToTree(messages));
        body.put("stream", stream);
        body.put("temperature", config.temperature());
        body.put("max_tokens", config.maxTokens());
        if (config.disableThinking()) {
            body.put("reasoning_effort", "none");                                  // Ollama /v1, OpenAI-Stil
            body.putObject("chat_template_kwargs").put("enable_thinking", false);   // llama.cpp / vLLM (Qwen)
        }
        if (config.extraBody() != null) {
            config.extraBody().forEach((k, v) -> body.set(k, mapper.valueToTree(v)));
        }
        return body;
    }

    private HttpRequest post(ObjectNode body, Duration timeout) throws IOException {
        var builder = HttpRequest.newBuilder(config.baseUrl().resolve("/v1/chat/completions"))
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body), StandardCharsets.UTF_8));
        if (config.apiKey() != null && !config.apiKey().isBlank()) {
            builder.header("Authorization", "Bearer " + config.apiKey());
        }
        return builder.build();
    }
}
