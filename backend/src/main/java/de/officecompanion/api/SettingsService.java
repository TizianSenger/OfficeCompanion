package de.officecompanion.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.officecompanion.config.LocalOnlyGuard;
import de.officecompanion.config.OfficeCompanionProperties;
import de.officecompanion.llm.OpenAiEndpoints;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Liest und schreibt die Einstellungen in {@code <home>/config.json}. Die laufende Konfiguration ändert sich
 * erst nach einem Neustart des Backends (die App startet es dafür neu).
 */
@Service
public class SettingsService {

    public record Llm(String provider, String baseUrl, String model, String apiKey, int contextSize, double temperature,
                      int maxTokens, String keepAlive) {
    }

    public record Memory(String embeddingModel, int topK, boolean summarize) {
    }

    public record Speech(String sttModelFile, String language, String ttsEngine, String piperVoice, double lengthScale,
                         String kokoroBaseUrl, String kokoroVoice) {
    }

    public record Assistant(String name, String systemPrompt, int idleTimeoutSeconds) {
    }

    public record Face(boolean enabled, double matchThreshold, int minFaceSize, int leaveTimeoutSeconds,
                       boolean greetGuests, String guestGreeting) {
    }

    public record Weather(boolean enabled, String location) {
    }

    public record Settings(Llm llm, Memory memory, Speech speech, Assistant assistant, Face face, Weather weather) {
    }

    public record TestResult(boolean ok, String message, List<String> models) {
    }

    private static final Set<String> PROVIDERS = Set.of("ollama", "openai");
    private static final Set<String> TTS_ENGINES = Set.of("piper", "kokoro");

    private final OfficeCompanionProperties props;
    private final ObjectMapper mapper;
    private final HttpClient http;
    /** Google Gemini als Sprachmodell freigegeben (OC_CLOUD_LLM=1, nur über die .env, siehe LocalOnlyGuard). */
    private final boolean cloudLlm;

    public SettingsService(OfficeCompanionProperties props, ObjectMapper mapper, HttpClient http,
                           @Value("${OC_CLOUD_LLM:false}") boolean cloudLlm) {
        this.cloudLlm = cloudLlm;
        this.props = props;
        this.mapper = mapper.copy().enable(SerializationFeature.INDENT_OUTPUT);
        this.http = http;
    }

    private Path configFile() {
        return props.homeDir().resolve("config.json");
    }

    /** Die aktuell wirksamen Einstellungen (Stand beim Start des Backends). */
    public Settings current() {
        var l = props.llm();
        var t = props.tts();
        var f = props.face();
        return new Settings(
                new Llm(l.provider(), l.baseUrl().toString(), l.model(), l.apiKey() == null ? "" : l.apiKey(),
                        l.contextSize(), l.temperature(), l.maxTokens(), l.keepAlive()),
                new Memory(props.memory().embeddingModel(), props.memory().topK(), props.memory().summarize()),
                new Speech(props.stt().modelFile(), props.stt().language(), t.engine(), t.piper().voice(),
                        t.piper().lengthScale(), t.kokoro().baseUrl().toString(), t.kokoro().voice()),
                new Assistant(props.assistant().name(), props.assistant().systemPrompt(),
                        (int) props.conversation().idleTimeout().toSeconds()),
                new Face(f.enabled(), f.matchThreshold(), f.minFaceSize(), (int) f.leaveTimeout().toSeconds(),
                        f.greetGuests(), f.guestGreeting()),
                new Weather(props.weather().enabled(), props.weather().location() == null ? "" : props.weather().location()));
    }

    /** Prüft und speichert die Einstellungen in config.json (andere Schlüssel bleiben erhalten). */
    public synchronized void save(Settings s) throws IOException {
        validate(s);
        Path file = configFile();
        ObjectNode root = Files.exists(file)
                ? (ObjectNode) mapper.readTree(Files.readString(file, StandardCharsets.UTF_8))
                : mapper.createObjectNode();
        ObjectNode oc = obj(root, "officecompanion");

        ObjectNode llm = obj(oc, "llm");
        // Google aus der .env (nur Testrechner) nie in config.json übernehmen: kein Key in der Datei, und ohne
        // .env läuft die App wieder mit dem lokalen Modell statt an der Datenschutz-Sperre zu scheitern.
        boolean fromDotEnv = cloudLlm && LocalOnlyGuard.isGoogleGemini(URI.create(s.llm().baseUrl().strip()));
        if (!fromDotEnv) {
            llm.put("provider", s.llm().provider());
            llm.put("base-url", s.llm().baseUrl().strip());
            llm.put("model", s.llm().model().strip());
            llm.put("api-key", s.llm().apiKey() == null ? "" : s.llm().apiKey());
        }
        llm.put("context-size", s.llm().contextSize());
        llm.put("temperature", s.llm().temperature());
        llm.put("max-tokens", s.llm().maxTokens());
        llm.put("keep-alive", s.llm().keepAlive() == null ? "" : s.llm().keepAlive());

        ObjectNode memory = obj(oc, "memory");
        if (!fromDotEnv) {
            memory.put("embedding-model", s.memory().embeddingModel().strip());
        }
        memory.put("top-k", s.memory().topK());
        memory.put("summarize", s.memory().summarize());

        ObjectNode stt = obj(oc, "stt");
        stt.put("model-file", s.speech().sttModelFile().strip());
        stt.put("language", s.speech().language().strip());
        ObjectNode tts = obj(oc, "tts");
        tts.put("engine", s.speech().ttsEngine());
        ObjectNode piper = obj(tts, "piper");
        piper.put("voice", s.speech().piperVoice().strip());
        piper.put("length-scale", s.speech().lengthScale());
        ObjectNode kokoro = obj(tts, "kokoro");
        kokoro.put("base-url", s.speech().kokoroBaseUrl().strip());
        kokoro.put("voice", s.speech().kokoroVoice().strip());

        ObjectNode assistant = obj(oc, "assistant");
        assistant.put("name", s.assistant().name().strip());
        assistant.put("system-prompt", s.assistant().systemPrompt().strip());
        obj(oc, "conversation").put("idle-timeout", s.assistant().idleTimeoutSeconds() + "s");

        ObjectNode face = obj(oc, "face");
        face.put("enabled", s.face().enabled());
        face.put("match-threshold", s.face().matchThreshold());
        face.put("min-face-size", s.face().minFaceSize());
        face.put("leave-timeout", s.face().leaveTimeoutSeconds() + "s");
        face.put("greet-guests", s.face().greetGuests());
        face.put("guest-greeting", s.face().guestGreeting().strip());

        ObjectNode weather = obj(oc, "weather");
        weather.put("enabled", s.weather().enabled());
        weather.put("location", s.weather().location() == null ? "" : s.weather().location().strip());

        Files.createDirectories(file.getParent());
        Path tmp = file.resolveSibling("config.json.tmp");
        Files.writeString(tmp, mapper.writeValueAsString(root), StandardCharsets.UTF_8);
        Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
    }

    private static ObjectNode obj(ObjectNode parent, String key) {
        JsonNode n = parent.get(key);
        return n instanceof ObjectNode o ? o : parent.putObject(key);
    }

    private void validate(Settings s) {
        var errors = new ArrayList<String>();
        if (s.llm() == null || s.memory() == null || s.speech() == null || s.assistant() == null || s.face() == null
                || s.weather() == null) {
            throw bad("Incomplete settings.");
        }
        if (!PROVIDERS.contains(s.llm().provider())) {
            errors.add("LLM provider must be ollama or openai.");
        }
        checkLlmUrl(s.llm().baseUrl(), errors);
        checkNetworkUrl("Kokoro address", s.speech().kokoroBaseUrl(), errors);
        if (blank(s.llm().model())) {
            errors.add("Please choose a model.");
        }
        if (s.llm().contextSize() < 1024 || s.llm().contextSize() > 262_144) {
            errors.add("Context size must be between 1024 and 262144.");
        }
        if (s.llm().temperature() < 0 || s.llm().temperature() > 2) {
            errors.add("Temperature must be between 0 and 2.");
        }
        if (s.llm().maxTokens() < 32 || s.llm().maxTokens() > 8192) {
            errors.add("Maximum answer length must be between 32 and 8192 tokens.");
        }
        if (blank(s.memory().embeddingModel())) {
            errors.add("Please choose an embedding model.");
        }
        if (s.memory().topK() < 0 || s.memory().topK() > 20) {
            errors.add("Memories in the prompt must be between 0 and 20.");
        }
        if (blank(s.speech().sttModelFile()) || !s.speech().sttModelFile().matches("[\\w.\\-]+\\.bin")) {
            errors.add("The Whisper model must be a file name like ggml-large-v3-turbo.bin.");
        }
        if (!TTS_ENGINES.contains(s.speech().ttsEngine())) {
            errors.add("Speech output must be piper or kokoro.");
        }
        if (blank(s.speech().piperVoice()) || !s.speech().piperVoice().matches("[a-z]{2,3}_[A-Z]{2}-[\\w\\-]+-(x_low|low|medium|high)")) {
            errors.add("The Piper voice must look like en_US-lessac-high.");
        }
        if (s.speech().lengthScale() < 0.5 || s.speech().lengthScale() > 2) {
            errors.add("Speaking rate must be between 0.5 and 2.");
        }
        if (blank(s.assistant().name()) || blank(s.assistant().systemPrompt())) {
            errors.add("Name and system prompt must not be empty.");
        }
        if (s.assistant().idleTimeoutSeconds() < 10 || s.assistant().idleTimeoutSeconds() > 3600) {
            errors.add("Conversation timeout must be between 10 and 3600 seconds.");
        }
        if (s.face().matchThreshold() < 0.2 || s.face().matchThreshold() > 0.9) {
            errors.add("Recognition threshold must be between 0.2 and 0.9.");
        }
        if (s.face().minFaceSize() < 20 || s.face().minFaceSize() > 400) {
            errors.add("Minimum face size must be between 20 and 400 pixels.");
        }
        if (s.face().leaveTimeoutSeconds() < 2 || s.face().leaveTimeoutSeconds() > 120) {
            errors.add("'Person left after' must be between 2 and 120 seconds.");
        }
        if (blank(s.face().guestGreeting())) {
            errors.add("The greeting must not be empty.");
        }
        if (s.weather().location() != null && s.weather().location().strip().length() > 80) {
            errors.add("The weather location must be at most 80 characters.");
        }
        if (!errors.isEmpty()) {
            throw bad(String.join(" ", errors));
        }
    }

    /** Sprachmodell/Kokoro: dieser Rechner oder ein Rechner im lokalen Netz. */
    private static void checkNetworkUrl(String what, String url, List<String> errors) {
        try {
            URI uri = URI.create(url.strip());
            if (uri.getScheme() == null || !uri.getScheme().startsWith("http")) {
                errors.add(what + " must start with http://.");
                return;
            }
            LocalOnlyGuard.requireLocalNetwork(what, uri);
        } catch (IllegalStateException e) {
            errors.add(e.getMessage());
        } catch (IllegalArgumentException | NullPointerException e) {
            errors.add(what + " is not a valid address.");
        }
    }

    /** Sprachmodell: wie checkNetworkUrl – nur mit Freigabe aus der .env zusätzlich Google Gemini. */
    private void checkLlmUrl(String url, List<String> errors) {
        try {
            if (cloudLlm && LocalOnlyGuard.isGoogleGemini(URI.create(url.strip()))) {
                return;
            }
        } catch (IllegalArgumentException | NullPointerException ignored) {
            // unten als ungültige Adresse gemeldet
        }
        checkNetworkUrl("LLM address", url, errors);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    /** Verbindungstest: Ist der Server erreichbar, welche Modelle gibt es? */
    public TestResult testLlm(String provider, String baseUrl, String apiKey) {
        var errors = new ArrayList<String>();
        checkLlmUrl(baseUrl == null ? "" : baseUrl, errors);
        if (!errors.isEmpty()) {
            return new TestResult(false, String.join(" ", errors), List.of());
        }
        boolean ollama = "ollama".equalsIgnoreCase(provider);
        URI base = URI.create(baseUrl.strip());
        URI uri = ollama ? base.resolve("/api/tags") : OpenAiEndpoints.resolve(base, "models");
        try {
            var builder = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(4)).GET();
            if (!ollama && apiKey != null && !apiKey.isBlank()) {
                builder.header("Authorization", "Bearer " + apiKey);
            }
            HttpResponse<String> r = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() != 200) {
                return new TestResult(false, "Server answered with HTTP " + r.statusCode(), List.of());
            }
            JsonNode root = mapper.readTree(r.body());
            var models = new ArrayList<String>();
            for (JsonNode m : ollama ? root.path("models") : root.path("data")) {
                // Google listet "models/gemini-…", erwartet beim Aufruf aber "gemini-…"
                models.add(ollama ? m.path("name").asText() : m.path("id").asText().replaceFirst("^models/", ""));
            }
            models.sort(String::compareToIgnoreCase);
            return new TestResult(true, "Connected – " + models.size() + " models found.", models);
        } catch (IOException e) {
            return new TestResult(false, "Not reachable: " + e.getMessage(), List.of());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new TestResult(false, "Cancelled", List.of());
        }
    }
}
