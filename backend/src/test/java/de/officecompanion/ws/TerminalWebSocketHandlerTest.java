package de.officecompanion.ws;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.import=optional:file:./does-not-exist.json[.yaml]",
        "officecompanion.services.autostart=false",
        "officecompanion.home=target/test-home"})
class TerminalWebSocketHandlerTest {

    @LocalServerPort
    int port;

    @Autowired
    ObjectMapper mapper;

    private final BlockingQueue<String> received = new LinkedBlockingQueue<>();

    private WebSocketSession connect(String origin) throws Exception {
        var headers = new WebSocketHttpHeaders();
        headers.setOrigin(origin);
        return new StandardWebSocketClient()
                .execute(new TextWebSocketHandler() {
                    @Override
                    protected void handleTextMessage(WebSocketSession s, TextMessage m) {
                        received.add(m.getPayload());
                    }
                }, headers, URI.create("ws://127.0.0.1:" + port + "/ws"))
                .get(5, TimeUnit.SECONDS);
    }

    private JsonNode next() throws Exception {
        String raw = received.poll(5, TimeUnit.SECONDS);
        assertThat(raw).as("Antwort vom Server").isNotNull();
        return mapper.readTree(raw);
    }

    private JsonNode nextOfType(String type) throws Exception {
        for (int i = 0; i < 10; i++) {
            JsonNode n = next();
            if (n.get("type").asText().equals(type)) {
                return n;
            }
        }
        throw new AssertionError("Keine Nachricht vom Typ " + type);
    }

    @Test
    void helloReturnsWelcomeServicesAndStatus() throws Exception {
        try (WebSocketSession session = connect("http://localhost:5173")) {
            session.sendMessage(new TextMessage("{\"type\":\"hello\",\"clientVersion\":\"test\"}"));
            assertThat(next().get("type").asText()).isEqualTo("welcome");
            JsonNode services = next();
            assertThat(services.get("type").asText()).isEqualTo("services");
            assertThat(services.get("services")).hasSize(4); // llm, stt, tts, face
            assertThat(next().get("dialogState").asText()).isEqualTo("IDLE");

            session.sendMessage(new TextMessage("{\"type\":\"ping\",\"ts\":42}"));
            assertThat(nextOfType("pong").get("ts").asLong()).isEqualTo(42);
        }
    }

    @Test
    void typedTextWhileLlmNotReadyGivesTranscriptAndError() throws Exception {
        try (WebSocketSession session = connect("app://officecompanion")) {
            session.sendMessage(new TextMessage("{\"type\":\"user_text\",\"text\":\"Hallo\"}"));
            assertThat(nextOfType("transcript").get("text").asText()).isEqualTo("Hallo");
            assertThat(nextOfType("error").get("message").asText()).contains("language model");
        }
    }

    @Test
    void invalidMessageYieldsError() throws Exception {
        try (WebSocketSession session = connect("http://localhost:5173")) {
            session.sendMessage(new TextMessage("{\"type\":\"gibtsnicht\"}"));
            assertThat(next().get("type").asText()).isEqualTo("error");
        }
    }

    @Test
    void foreignOriginIsRejected() {
        assertThatThrownBy(() -> connect("https://evil.example.com")).isNotNull();
    }
}
