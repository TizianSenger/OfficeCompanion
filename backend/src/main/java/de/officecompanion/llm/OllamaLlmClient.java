package de.officecompanion.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.officecompanion.config.OfficeCompanionProperties;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Ollama über die native API ({@code /api/chat}). Gegenüber der OpenAI-kompatiblen Schnittstelle
 * lassen sich hier Thinking, Kontextgröße und keep_alive (Modell im VRAM halten) zuverlässig steuern.
 */
public class OllamaLlmClient implements LlmClient {

    private final HttpClient http;
    private final ObjectMapper mapper;
    private final OfficeCompanionProperties.Llm config;

    public OllamaLlmClient(HttpClient http, ObjectMapper mapper, OfficeCompanionProperties.Llm config) {
        this.http = http;
        this.mapper = mapper;
        this.config = config;
    }

    @Override
    public void warmUp() throws IOException, InterruptedException {
        HttpResponse<String> tags;
        try {
            tags = http.send(HttpRequest.newBuilder(config.baseUrl().resolve("/api/tags"))
                    .timeout(Duration.ofSeconds(5)).GET().build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new IOException("Ollama ist unter " + config.baseUrl() + " nicht erreichbar – läuft Ollama?", e);
        }
        boolean found = false;
        for (JsonNode m : mapper.readTree(tags.body()).path("models")) {
            String name = m.path("name").asText();
            if (name.equals(config.model()) || name.equals(config.model() + ":latest")) {
                found = true;
                break;
            }
        }
        if (!found) {
            throw new IllegalStateException("Modell '" + config.model() + "' ist in Ollama nicht installiert – "
                    + "bitte unter Einstellungen → Sprachmodell ein installiertes Modell wählen");
        }
        // Modell mit genau den Optionen laden, die später verwendet werden (sonst lädt Ollama neu).
        ObjectNode body = baseRequest(List.of(), List.of(), false);
        HttpResponse<String> load = http.send(post(body, Duration.ofMinutes(5)), HttpResponse.BodyHandlers.ofString());
        if (load.statusCode() != 200) {
            throw new IOException("Ollama konnte das Modell nicht laden: HTTP " + load.statusCode() + " " + load.body());
        }
    }

    @Override
    public String streamChat(List<ChatMessage> messages, Consumer<String> onDelta, CancelToken cancel)
            throws IOException, InterruptedException {
        return chat(messages, List.of(), onDelta, cancel).text();
    }

    /** Modelle ohne Werkzeugunterstützung lehnt Ollama mit einem Fehler ab – dann ohne Werkzeuge weiter. */
    private volatile boolean toolsUnsupported;

    @Override
    public Result chat(List<ChatMessage> messages, List<ToolSpec> tools, Consumer<String> onDelta, CancelToken cancel)
            throws IOException, InterruptedException {
        List<ToolSpec> effectiveTools = toolsUnsupported ? List.of() : tools;
        HttpResponse<Stream<String>> response = http.send(post(baseRequest(messages, effectiveTools, true), config.requestTimeout()),
                HttpResponse.BodyHandlers.ofLines());
        var full = new StringBuilder();
        var calls = new ArrayList<ToolCall>();
        try (Stream<String> lines = response.body()) {
            cancel.onCancel(lines::close);
            if (response.statusCode() != 200) {
                String error = String.join(" ", lines.limit(5).toList());
                if (!effectiveTools.isEmpty() && error.contains("does not support tools")) {
                    toolsUnsupported = true;
                    return chat(messages, List.of(), onDelta, cancel);
                }
                throw new IOException("Ollama antwortet mit HTTP " + response.statusCode() + ": " + error);
            }
            Iterator<String> it = lines.iterator();
            while (!cancel.isCancelled() && it.hasNext()) {
                String line = it.next();
                if (line.isBlank()) {
                    continue;
                }
                JsonNode chunk = mapper.readTree(line);
                if (chunk.hasNonNull("error")) {
                    throw new IOException("Ollama: " + chunk.get("error").asText());
                }
                JsonNode message = chunk.path("message");
                String delta = message.path("content").asText("");
                if (!delta.isEmpty()) {
                    full.append(delta);
                    onDelta.accept(delta);
                }
                for (JsonNode tc : message.path("tool_calls")) {
                    JsonNode fn = tc.path("function");
                    @SuppressWarnings("unchecked")
                    Map<String, Object> args = mapper.convertValue(fn.path("arguments"), Map.class);
                    calls.add(new ToolCall("call_" + (calls.size() + 1), fn.path("name").asText(), args == null ? Map.of() : args));
                }
                if (chunk.path("done").asBoolean(false)) {
                    break;
                }
            }
        } catch (IOException | RuntimeException e) {
            if (!cancel.isCancelled()) {
                throw e;
            }
        }
        return new Result(full.toString(), calls);
    }

    private ObjectNode baseRequest(List<ChatMessage> messages, List<ToolSpec> tools, boolean stream) {
        ObjectNode body = mapper.createObjectNode();
        body.put("model", config.model());
        ArrayNode msgs = body.putArray("messages");
        for (ChatMessage m : messages) {
            ObjectNode n = msgs.addObject();
            n.put("role", m.role());
            n.put("content", m.content() == null ? "" : m.content());
            if (m.toolCalls() != null && !m.toolCalls().isEmpty()) {
                ArrayNode tc = n.putArray("tool_calls");
                for (ToolCall c : m.toolCalls()) {
                    ObjectNode fn = tc.addObject().putObject("function");
                    fn.put("name", c.name());
                    fn.set("arguments", mapper.valueToTree(c.arguments()));
                }
            }
            if (m.toolName() != null) {
                n.put("tool_name", m.toolName());
            }
        }
        if (tools != null && !tools.isEmpty()) {
            body.set("tools", mapper.valueToTree(tools.stream().map(ToolSpec::toJson).toList()));
        }
        body.put("stream", stream);
        if (config.disableThinking()) {
            body.put("think", false);
        }
        String keepAlive = config.keepAlive();
        if (keepAlive != null && !keepAlive.isBlank()) {
            if (keepAlive.matches("-?\\d+")) {
                body.put("keep_alive", Long.parseLong(keepAlive));
            } else {
                body.put("keep_alive", keepAlive);
            }
        }
        ObjectNode options = body.putObject("options");
        options.put("temperature", config.temperature());
        options.put("num_ctx", config.contextSize());
        options.put("num_predict", config.maxTokens());
        if (config.extraBody() != null) {
            config.extraBody().forEach((k, v) -> body.set(k, mapper.valueToTree(v)));
        }
        return body;
    }

    private HttpRequest post(ObjectNode body, Duration timeout) throws IOException {
        return HttpRequest.newBuilder(config.baseUrl().resolve("/api/chat"))
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body), StandardCharsets.UTF_8))
                .build();
    }
}
