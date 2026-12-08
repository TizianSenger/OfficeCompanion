package de.officecompanion.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.officecompanion.FakeHttpServer;
import de.officecompanion.TestConfigs;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class LlmClientsTest {

    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void ollamaStreamsDeltasAndSendsNoThinkOptions() throws Exception {
        try (var server = new FakeHttpServer((req, ex) -> FakeHttpServer.streamLines(ex, "application/x-ndjson", List.of(
                "{\"message\":{\"role\":\"assistant\",\"content\":\"Hallo \"},\"done\":false}",
                "{\"message\":{\"role\":\"assistant\",\"content\":\"Anna!\"},\"done\":false}",
                "{\"message\":{\"role\":\"assistant\",\"content\":\"\"},\"done\":true}")))) {
            var client = new OllamaLlmClient(http, mapper, TestConfigs.llm(server.baseUrl(), "ollama"));
            var deltas = new ArrayList<String>();
            String full = client.streamChat(List.of(ChatMessage.user("Hi")), deltas::add, new CancelToken());

            assertThat(full).isEqualTo("Hallo Anna!");
            assertThat(deltas).containsExactly("Hallo ", "Anna!");
            JsonNode body = mapper.readTree(server.requests.getFirst().body());
            assertThat(server.requests.getFirst().path()).isEqualTo("/api/chat");
            assertThat(body.path("think").asBoolean(true)).isFalse();
            assertThat(body.path("keep_alive").asInt()).isEqualTo(-1);
            assertThat(body.path("options").path("num_ctx").asInt()).isEqualTo(4096);
        }
    }

    @Test
    void ollamaWarmUpReportsMissingModel() throws Exception {
        try (var server = new FakeHttpServer((req, ex) -> FakeHttpServer.respond(ex, 200, "application/json",
                "{\"models\":[{\"name\":\"anderes:latest\"}]}".getBytes(StandardCharsets.UTF_8)))) {
            var client = new OllamaLlmClient(http, mapper, TestConfigs.llm(server.baseUrl(), "ollama"));
            assertThatThrownBy(client::warmUp).hasMessageContaining("qwen-test").hasMessageContaining("not installed");
        }
    }

    @Test
    void ollamaWarmUpLoadsModel() throws Exception {
        try (var server = new FakeHttpServer((req, ex) -> FakeHttpServer.respond(ex, 200, "application/json",
                (req.path().equals("/api/tags") ? "{\"models\":[{\"name\":\"qwen-test\"}]}" : "{\"done\":true}")
                        .getBytes(StandardCharsets.UTF_8)))) {
            new OllamaLlmClient(http, mapper, TestConfigs.llm(server.baseUrl(), "ollama")).warmUp();
            assertThat(server.requests).extracting(FakeHttpServer.Request::path).containsExactly("/api/tags", "/api/chat");
            assertThat(mapper.readTree(server.requests.get(1).body()).path("messages")).isEmpty();
        }
    }

    @Test
    void openAiParsesServerSentEvents() throws Exception {
        try (var server = new FakeHttpServer((req, ex) -> FakeHttpServer.streamLines(ex, "text/event-stream", List.of(
                "data: {\"choices\":[{\"delta\":{\"role\":\"assistant\"}}]}", "",
                "data: {\"choices\":[{\"delta\":{\"content\":\"Guten \"}}]}", "",
                "data: {\"choices\":[{\"delta\":{\"content\":\"Tag.\"}}]}", "",
                "data: [DONE]")))) {
            var client = new OpenAiLlmClient(http, mapper, TestConfigs.llm(server.baseUrl(), "openai"));
            String full = client.streamChat(List.of(ChatMessage.user("Hi")), d -> { }, new CancelToken());

            assertThat(full).isEqualTo("Guten Tag.");
            JsonNode body = mapper.readTree(server.requests.getFirst().body());
            assertThat(server.requests.getFirst().path()).isEqualTo("/v1/chat/completions");
            assertThat(body.path("chat_template_kwargs").path("enable_thinking").asBoolean(true)).isFalse();
        }
    }

    @Test
    void ollamaParsesToolCallsAndSendsTools() throws Exception {
        try (var server = new FakeHttpServer((req, ex) -> FakeHttpServer.streamLines(ex, "application/x-ndjson", List.of(
                "{\"message\":{\"role\":\"assistant\",\"content\":\"\",\"tool_calls\":[{\"function\":{\"name\":\"merke_dir\","
                        + "\"arguments\":{\"fakt\":\"Anna mag Tee.\"}}}]},\"done\":false}",
                "{\"message\":{\"content\":\"\"},\"done\":true}")))) {
            var client = new OllamaLlmClient(http, mapper, TestConfigs.llm(server.baseUrl(), "ollama"));
            var tools = List.of(ToolSpec.withString("merke_dir", "Merkt sich etwas", "fakt", "Der Fakt"));
            LlmClient.Result r = client.chat(List.of(ChatMessage.user("Merk dir: ich mag Tee")), tools, d -> { }, new CancelToken());

            assertThat(r.toolCalls()).singleElement().satisfies(c -> {
                assertThat(c.name()).isEqualTo("merke_dir");
                assertThat(c.argument("fakt")).isEqualTo("Anna mag Tee.");
            });
            JsonNode body = mapper.readTree(server.requests.getFirst().body());
            assertThat(body.path("tools").get(0).path("function").path("name").asText()).isEqualTo("merke_dir");
        }
    }

    @Test
    void openAiAccumulatesStreamedToolCallArguments() throws Exception {
        try (var server = new FakeHttpServer((req, ex) -> FakeHttpServer.streamLines(ex, "text/event-stream", List.of(
                "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"c1\",\"function\":{\"name\":\"suche_erinnerung\",\"arguments\":\"{\\\"anf\"}}]}}]}",
                "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"rage\\\": \\\"Urlaub\\\"}\"}}]}}]}",
                "data: [DONE]")))) {
            var client = new OpenAiLlmClient(http, mapper, TestConfigs.llm(server.baseUrl(), "openai"));
            LlmClient.Result r = client.chat(List.of(ChatMessage.user("Wo wollte ich hin?")),
                    List.of(ToolSpec.withString("suche_erinnerung", "Sucht", "anfrage", "Anfrage")), d -> { }, new CancelToken());
            assertThat(r.toolCalls()).singleElement().satisfies(c -> {
                assertThat(c.id()).isEqualTo("c1");
                assertThat(c.argument("anfrage")).isEqualTo("Urlaub");
            });
        }
    }

    @Test
    void openAiKeepsGeminiThoughtSignatureAndBasePath() throws Exception {
        try (var server = new FakeHttpServer((req, ex) -> FakeHttpServer.streamLines(ex, "text/event-stream", List.of(
                "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"extra_content\":{\"google\":{\"thought_signature\":\"sig1\"}},"
                        + "\"id\":\"c1\",\"type\":\"function\",\"function\":{\"name\":\"get_weather\",\"arguments\":\"{}\"}}]}}]}",
                "data: [DONE]")))) {
            // Basisadresse mit Pfad wie bei Google: .../v1beta/openai/
            var client = new OpenAiLlmClient(http, mapper, TestConfigs.llm(server.baseUrl().resolve("/v1beta/openai/"), "openai"));
            var tools = List.of(ToolSpec.withString("get_weather", "Weather", "location", "Place"));
            LlmClient.Result r = client.chat(List.of(ChatMessage.user("Weather?")), tools, d -> { }, new CancelToken());
            ToolCall call = r.toolCalls().getFirst();
            assertThat(call.extra().path("google").path("thought_signature").asText()).isEqualTo("sig1");
            // Folgeanfrage mit dem Werkzeug-Ergebnis: Signatur muss unverändert zurückgehen
            client.chat(List.of(ChatMessage.user("Weather?"), ChatMessage.assistantToolCalls("", r.toolCalls()),
                    ChatMessage.toolResult(call, "Sunny")), tools, d -> { }, new CancelToken());
            assertThat(server.requests).extracting(FakeHttpServer.Request::path)
                    .containsOnly("/v1beta/openai/chat/completions");
            JsonNode sent = mapper.readTree(server.requests.get(1).body()).path("messages").path(1).path("tool_calls").path(0);
            assertThat(sent.path("extra_content").path("google").path("thought_signature").asText()).isEqualTo("sig1");
        }
    }

    @Test
    void cancelStopsStreamEarly() throws Exception {
        var lines = new ArrayList<String>();
        for (int i = 0; i < 200; i++) {
            lines.add("{\"message\":{\"content\":\"x\"},\"done\":false}");
        }
        try (var server = new FakeHttpServer((req, ex) -> {
            try {
                FakeHttpServer.streamLines(ex, "application/x-ndjson", lines);
            } catch (java.io.IOException ignored) {
                // Client hat abgebrochen
            }
        })) {
            var client = new OllamaLlmClient(http, mapper, TestConfigs.llm(server.baseUrl(), "ollama"));
            var cancel = new CancelToken();
            var count = new int[1];
            String full = client.streamChat(List.of(ChatMessage.user("Hi")), d -> {
                if (++count[0] == 3) {
                    cancel.cancel();
                }
            }, cancel);
            assertThat(full.length()).isLessThan(200);
        }
    }
}
