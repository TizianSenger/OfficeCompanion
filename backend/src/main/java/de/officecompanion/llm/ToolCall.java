package de.officecompanion.llm;

import java.util.Map;

/** Ein Werkzeugaufruf des LLM. */
public record ToolCall(String id, String name, Map<String, Object> arguments) {

    public String argument(String key) {
        Object v = arguments == null ? null : arguments.get(key);
        return v == null ? "" : v.toString();
    }
}
