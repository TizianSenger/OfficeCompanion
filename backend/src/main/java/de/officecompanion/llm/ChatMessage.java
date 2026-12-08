package de.officecompanion.llm;

import java.util.List;

/**
 * Eine Nachricht im Chat mit dem LLM. Für Tool-Aufrufe trägt die Assistenten-Nachricht
 * {@code toolCalls}, die Antwort darauf hat die Rolle "tool".
 */
public record ChatMessage(String role, String content, List<ToolCall> toolCalls, String toolCallId, String toolName) {

    public ChatMessage(String role, String content) {
        this(role, content, null, null, null);
    }

    public static ChatMessage system(String content) {
        return new ChatMessage("system", content);
    }

    public static ChatMessage user(String content) {
        return new ChatMessage("user", content);
    }

    public static ChatMessage assistant(String content) {
        return new ChatMessage("assistant", content);
    }

    public static ChatMessage assistantToolCalls(String content, List<ToolCall> calls) {
        return new ChatMessage("assistant", content == null ? "" : content, List.copyOf(calls), null, null);
    }

    public static ChatMessage toolResult(ToolCall call, String result) {
        return new ChatMessage("tool", result, null, call.id(), call.name());
    }
}
