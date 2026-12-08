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
import java.util.TreeMap;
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
        ObjectNode body = baseRequest(List.of(ChatMessage.user("Hello")), List.of(), false);
        body.put("max_tokens", 1);
        HttpResponse<String> response;
        try {
            response = http.send(post(body, Duration.ofMinutes(5)), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new IOException("LLM server not reachable at " + config.baseUrl(), e);
        }
        if (response.statusCode() != 200) {
            throw new IOException("LLM server answered with HTTP " + response.statusCode() + ": " + response.body());
        }
    }

    @Override
    public String streamChat(List<ChatMessage> messages, Consumer<String> onDelta, CancelToken cancel)
            throws IOException, InterruptedException {
        return chat(messages, List.of(), onDelta, cancel).text();
    }

    private static final class PartialCall {
        String id;
        String name = "";
        final StringBuilder args = new StringBuilder();
        JsonNode extra;
    }

    /** Server/Modelle ohne Werkzeugunterstützung antworten mit HTTP 400 – dann ohne Werkzeuge weiter. */
    private volatile boolean toolsUnsupported;

    @Override
    public Result chat(List<ChatMessage> messages, List<ToolSpec> tools, Consumer<String> onDelta, CancelToken cancel)
            throws IOException, InterruptedException {
        List<ToolSpec> effectiveTools = toolsUnsupported ? List.of() : tools;
        HttpResponse<Stream<String>> response = http.send(post(baseRequest(messages, effectiveTools, true), config.requestTimeout()),
                HttpResponse.BodyHandlers.ofLines());
        var full = new StringBuilder();
        Map<Integer, PartialCall> partial = new TreeMap<>();
        try (Stream<String> lines = response.body()) {
            cancel.onCancel(lines::close);
            if (response.statusCode() != 200) {
                String error = String.join(" ", lines.limit(5).toList());
                if (!effectiveTools.isEmpty() && response.statusCode() == 400 && error.toLowerCase().contains("tool")) {
                    toolsUnsupported = true;
                    return chat(messages, List.of(), onDelta, cancel);
                }
                throw new IOException("LLM server answered with HTTP " + response.statusCode() + ": " + error);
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
                JsonNode delta = mapper.readTree(data).path("choices").path(0).path("delta");
                String text = delta.path("content").asText("");
                if (!text.isEmpty()) {
                    full.append(text);
                    onDelta.accept(text);
                }
                for (JsonNode tc : delta.path("tool_calls")) {
                    PartialCall p = partial.computeIfAbsent(tc.path("index").asInt(partial.size()), i -> new PartialCall());
                    if (tc.hasNonNull("id")) {
                        p.id = tc.get("id").asText();
                    }
                    if (tc.hasNonNull("extra_content")) {
                        p.extra = tc.get("extra_content"); // Gemini: thought_signature, muss zurückgeschickt werden
                    }
                    JsonNode fn = tc.path("function");
                    if (fn.hasNonNull("name")) {
                        p.name += fn.get("name").asText();
                    }
                    if (fn.hasNonNull("arguments")) {
                        p.args.append(fn.get("arguments").asText());
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            if (!cancel.isCancelled()) {
                throw e;
            }
        }
        var calls = new ArrayList<ToolCall>();
        for (PartialCall p : partial.values()) {
            Map<String, Object> args;
            try {
                @SuppressWarnings("unchecked")
                Map<String, Object> parsed = p.args.isEmpty() ? Map.of() : mapper.readValue(p.args.toString(), Map.class);
                args = parsed;
            } catch (IOException e) {
                args = Map.of();
            }
            calls.add(new ToolCall(p.id != null ? p.id : "call_" + (calls.size() + 1), p.name, args, p.extra));
        }
        return new Result(full.toString(), calls);
    }

    private ObjectNode baseRequest(List<ChatMessage> messages, List<ToolSpec> tools, boolean stream) throws IOException {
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
                    ObjectNode call = tc.addObject();
                    call.put("id", c.id());
                    call.put("type", "function");
                    if (c.extra() != null) {
                        call.set("extra_content", c.extra());
                    }
                    ObjectNode fn = call.putObject("function");
                    fn.put("name", c.name());
                    fn.put("arguments", mapper.writeValueAsString(c.arguments()));
                }
            }
            if (m.toolCallId() != null) {
                n.put("tool_call_id", m.toolCallId());
            }
        }
        if (tools != null && !tools.isEmpty()) {
            body.set("tools", mapper.valueToTree(tools.stream().map(ToolSpec::toJson).toList()));
        }
        body.put("stream", stream);
        body.put("temperature", config.temperature());
        body.put("max_tokens", config.maxTokens());
        if (config.disableThinking()) {
            if (OpenAiEndpoints.isGoogle(config.baseUrl())) {
                // Gemini: "none" geht nur bei 2.5-Modellen, ab Gemini 3 ist "minimal" die niedrigste Stufe.
                body.put("reasoning_effort", "minimal");
            } else {
                body.put("reasoning_effort", "none");                                  // Ollama /v1, OpenAI-Stil
                body.putObject("chat_template_kwargs").put("enable_thinking", false);   // llama.cpp / vLLM (Qwen)
            }
        }
        if (config.extraBody() != null) {
            config.extraBody().forEach((k, v) -> body.set(k, mapper.valueToTree(v)));
        }
        return body;
    }

    private HttpRequest post(ObjectNode body, Duration timeout) throws IOException {
        var builder = HttpRequest.newBuilder(OpenAiEndpoints.resolve(config.baseUrl(), "chat/completions"))
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body), StandardCharsets.UTF_8));
        if (config.apiKey() != null && !config.apiKey().isBlank()) {
            builder.header("Authorization", "Bearer " + config.apiKey());
        }
        return builder.build();
    }
}
