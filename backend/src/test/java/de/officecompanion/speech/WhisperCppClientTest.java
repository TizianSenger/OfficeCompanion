package de.officecompanion.speech;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.officecompanion.FakeHttpServer;
import de.officecompanion.TestConfigs;
import de.officecompanion.config.OfficeCompanionProperties;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class WhisperCppClientTest {

    @Test
    void sendsWavAsMultipartAndCleansText() throws Exception {
        try (var server = new FakeHttpServer((req, ex) -> FakeHttpServer.respond(ex, 200, "application/json",
                "{\"text\":\" Hallo Welt.\\n\"}".getBytes(StandardCharsets.UTF_8)))) {
            var props = Mockito.mock(OfficeCompanionProperties.class);
            Mockito.when(props.stt()).thenReturn(TestConfigs.stt(server.baseUrl()));
            var client = new WhisperCppClient(HttpClient.newHttpClient(), new ObjectMapper(), props);

            String text = client.transcribe(new byte[32_000]); // 1 s Stille

            assertThat(text).isEqualTo("Hallo Welt.");
            var req = server.requests.getFirst();
            assertThat(req.path()).isEqualTo("/inference");
            assertThat(req.contentType()).startsWith("multipart/form-data; boundary=");
            assertThat(req.bodyText()).contains("name=\"language\"\r\n\r\nen", "name=\"file\"", "RIFF", "WAVEfmt ");
        }
    }

    @Test
    void tooShortAudioIsSkipped() throws Exception {
        var props = Mockito.mock(OfficeCompanionProperties.class);
        Mockito.when(props.stt()).thenReturn(TestConfigs.stt(java.net.URI.create("http://127.0.0.1:1")));
        var client = new WhisperCppClient(HttpClient.newHttpClient(), new ObjectMapper(), props);
        assertThat(client.transcribe(new byte[1000])).isEmpty();
    }
}
