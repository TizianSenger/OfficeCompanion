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
            assertThatThrownBy(client::warmUp).hasMessageContaining("qwen-test").hasMessageContaining("fehlt");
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
