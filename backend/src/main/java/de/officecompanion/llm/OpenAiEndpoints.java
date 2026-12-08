package de.officecompanion.llm;

import java.net.URI;

/**
 * Adressen eines OpenAI-kompatiblen Servers.
 *
 * <p>Lokale Server (llama.cpp, LM Studio, Ollama) werden ohne Pfad eingetragen, z. B.
 * {@code http://127.0.0.1:8080} → {@code /v1/chat/completions}. Cloud-Dienste geben die Basisadresse mit
 * Pfad an, z. B. Google Gemini {@code https://generativelanguage.googleapis.com/v1beta/openai/} →
 * {@code /v1beta/openai/chat/completions}.
 */
public final class OpenAiEndpoints {

    private OpenAiEndpoints() {
    }

    /** @param name z. B. "chat/completions", "embeddings", "models" */
    public static URI resolve(URI base, String name) {
        String path = base.getPath();
        if (path == null || path.isEmpty() || path.equals("/")) {
            return base.resolve("/v1/" + name);
        }
        return base.resolve((path.endsWith("/") ? path : path + "/") + name);
    }

    /** Google Gemini (OpenAI-kompatible Schnittstelle von generativelanguage.googleapis.com)? */
    public static boolean isGoogle(URI base) {
        String host = base.getHost();
        return host != null && host.endsWith("googleapis.com");
    }
}
