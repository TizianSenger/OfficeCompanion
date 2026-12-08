package de.officecompanion.llm;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;

/**
 * Ein Werkzeugaufruf des LLM.
 *
 * @param extra herstellerspezifische Zusatzdaten, die unverändert zurückgeschickt werden müssen (Google Gemini:
 *              {@code extra_content} mit der "thought_signature"); sonst null
 */
public record ToolCall(String id, String name, Map<String, Object> arguments, JsonNode extra) {

    public ToolCall(String id, String name, Map<String, Object> arguments) {
        this(id, name, arguments, null);
    }

    public String argument(String key) {
        Object v = arguments == null ? null : arguments.get(key);
        return v == null ? "" : v.toString();
    }
}
