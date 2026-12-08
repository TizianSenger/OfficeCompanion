package de.officecompanion.llm;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import org.junit.jupiter.api.Test;

class OpenAiEndpointsTest {

    @Test
    void localServersWithoutPathUseV1() {
        assertThat(OpenAiEndpoints.resolve(URI.create("http://127.0.0.1:8080"), "chat/completions"))
                .hasToString("http://127.0.0.1:8080/v1/chat/completions");
        assertThat(OpenAiEndpoints.resolve(URI.create("http://192.168.1.50:1234/"), "models"))
                .hasToString("http://192.168.1.50:1234/v1/models");
    }

    @Test
    void baseUrlsWithPathAreExtended() {
        String google = "https://generativelanguage.googleapis.com/v1beta/openai/";
        assertThat(OpenAiEndpoints.resolve(URI.create(google), "chat/completions"))
                .hasToString("https://generativelanguage.googleapis.com/v1beta/openai/chat/completions");
        assertThat(OpenAiEndpoints.resolve(URI.create(google.substring(0, google.length() - 1)), "embeddings"))
                .hasToString("https://generativelanguage.googleapis.com/v1beta/openai/embeddings");
        assertThat(OpenAiEndpoints.isGoogle(URI.create(google))).isTrue();
        assertThat(OpenAiEndpoints.isGoogle(URI.create("http://127.0.0.1:8080"))).isFalse();
    }
}
