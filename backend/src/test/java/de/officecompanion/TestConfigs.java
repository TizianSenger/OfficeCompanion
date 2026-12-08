package de.officecompanion;

import de.officecompanion.config.OfficeCompanionProperties;
import java.net.URI;
import java.time.Duration;
import java.util.Map;

public final class TestConfigs {

    private TestConfigs() {
    }

    public static OfficeCompanionProperties.Llm llm(URI baseUrl, String provider) {
        return new OfficeCompanionProperties.Llm(provider, baseUrl, "qwen-test", "", 4096, "-1", 0.7, 200, true,
                Duration.ofSeconds(10), Map.of());
    }

    public static OfficeCompanionProperties.Stt stt(URI baseUrl) {
        return new OfficeCompanionProperties.Stt(baseUrl, false, "model.bin", "en", 4, Duration.ofSeconds(5));
    }

    public static OfficeCompanionProperties.Conversation conversation(Duration idle) {
        return new OfficeCompanionProperties.Conversation(10, idle);
    }

    public static OfficeCompanionProperties.Face face() {
        return new OfficeCompanionProperties.Face(true, "det.onnx", "rec.onnx", "", 320, 0.5f, 0.4f, 60,
                Duration.ofSeconds(3), Duration.ofSeconds(1), Duration.ofSeconds(6), true, "Hello guest!", Duration.ofMinutes(2), 0);
    }

    public static OfficeCompanionProperties.Assistant assistant() {
        return new OfficeCompanionProperties.Assistant("Companion", "Du bist {name}. Zeit: {datetime}.");
    }

    public static OfficeCompanionProperties.Memory memory() {
        return new OfficeCompanionProperties.Memory("bge-m3", 5, true);
    }

    /** Vollständige Properties mit Test-Assistent (für Komponenten, die das Ganze erwarten). */
    public static OfficeCompanionProperties assistantProps() {
        return props(".");
    }

    public static OfficeCompanionProperties props(String home) {
        return new OfficeCompanionProperties(home, llm(URI.create("http://127.0.0.1:1"), "ollama"),
                stt(URI.create("http://127.0.0.1:1")), null, conversation(Duration.ofMinutes(1)), assistant(), face(),
                memory(), new OfficeCompanionProperties.Weather(true, ""));
    }
}
