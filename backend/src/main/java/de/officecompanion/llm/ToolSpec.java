package de.officecompanion.llm;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Beschreibung eines Werkzeugs für das LLM (JSON-Schema der Parameter). */
public record ToolSpec(String name, String description, Map<String, Object> parameters) {

    /** Werkzeug mit genau einem Text-Parameter. */
    public static ToolSpec withString(String name, String description, String param, String paramDescription) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put(param, Map.of("type", "string", "description", paramDescription));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", props);
        schema.put("required", List.of(param));
        return new ToolSpec(name, description, schema);
    }

    public Map<String, Object> toJson() {
        return Map.of("type", "function", "function", Map.of("name", name, "description", description, "parameters", parameters));
    }
}
