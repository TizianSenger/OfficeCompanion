package de.officecompanion.speech;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.officecompanion.config.OfficeCompanionProperties;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Anbindung an den whisper.cpp-Server ({@code POST /inference}).
 * Das Audio wird nur im Speicher als WAV verpackt und verschickt, nie gespeichert.
 */
@Component
public class WhisperCppClient implements SttClient {

    private static final int SAMPLE_RATE = 16_000;

    private final HttpClient http;
    private final ObjectMapper mapper;
    private final OfficeCompanionProperties.Stt config;

    public WhisperCppClient(HttpClient http, ObjectMapper mapper, OfficeCompanionProperties props) {
        this.http = http;
        this.mapper = mapper;
        this.config = props.stt();
    }

    @Override
    public String transcribe(byte[] pcm16k) throws IOException, InterruptedException {
        if (pcm16k.length < SAMPLE_RATE / 5 * 2) { // unter 200 ms: keine Sprache
            return "";
        }
        String boundary = "----oc" + UUID.randomUUID();
        byte[] body = multipart(boundary, WavEncoder.pcm16Mono(pcm16k, SAMPLE_RATE));
        var request = HttpRequest.newBuilder(config.baseUrl().resolve("/inference"))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() != 200) {
            throw new IOException("whisper-server answered with HTTP " + response.statusCode());
        }
        String text = mapper.readTree(response.body()).path("text").asText("");
        return TranscriptFilter.clean(text);
    }

    private byte[] multipart(String boundary, byte[] wav) throws IOException {
        var out = new ByteArrayOutputStream(wav.length + 1024);
        field(out, boundary, "response_format", "json");
        field(out, boundary, "language", config.language());
        field(out, boundary, "temperature", "0.0");
        out.write(("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"utterance.wav\"\r\n"
                + "Content-Type: audio/wav\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(wav);
        out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return out.toByteArray();
    }

    private static void field(ByteArrayOutputStream out, String boundary, String name, String value) throws IOException {
        out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n"
                + value + "\r\n").getBytes(StandardCharsets.UTF_8));
    }
}
