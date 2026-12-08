package de.officecompanion.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class LocalOnlyGuardTest {

    @AfterEach
    void realDns() {
        LocalOnlyGuard.setResolver(InetAddress::getAllByName);
    }

    @Test
    void llmMayRunOnAnotherComputerInTheLocalNetwork() {
        for (String url : new String[] {"http://127.0.0.1:11434", "http://localhost:11434", "http://192.168.1.50:11434",
                "http://10.0.0.7:11434", "http://172.20.3.4:8080", "http://[fd12::5]:11434", "http://169.254.10.2:11434"}) {
            assertThat(LocalOnlyGuard.requireLocalNetwork("LLM", URI.create(url))).isNotNull();
        }
    }

    @Test
    void internetAddressesStayBlocked() {
        for (String url : new String[] {"http://8.8.8.8:11434", "http://172.32.0.1:11434", "http://[2001:4860::8888]:80"}) {
            assertThatThrownBy(() -> LocalOnlyGuard.requireLocalNetwork("LLM", URI.create(url)))
                    .hasMessageContaining("internet address");
        }
    }

    @Test
    void computerNamesAreCheckedByWhatTheyResolveTo() {
        LocalOnlyGuard.setResolver(host -> switch (host) {
            case "gpu-pc" -> new InetAddress[] {InetAddress.getByAddress(host, new byte[] {(byte) 192, (byte) 168, 0, 20})};
            case "sneaky" -> new InetAddress[] {InetAddress.getByAddress(host, new byte[] {(byte) 192, (byte) 168, 0, 21}),
                    InetAddress.getByAddress(host, new byte[] {34, 1, 2, 3})};
            default -> throw new UnknownHostException(host);
        });
        assertThat(LocalOnlyGuard.requireLocalNetwork("LLM", URI.create("http://gpu-pc:11434"))).isNotNull();
        assertThatThrownBy(() -> LocalOnlyGuard.requireLocalNetwork("LLM", URI.create("http://sneaky:11434")))
                .hasMessageContaining("34.1.2.3");
        // ausgeschaltet/unbekannt: App startet, der Dienst meldet "nicht erreichbar"
        assertThat(LocalOnlyGuard.requireLocalNetwork("LLM", URI.create("http://offline-pc:11434"))).isNotNull();
    }

    @Test
    void speechServicesStayOnThisComputer() {
        assertThatThrownBy(() -> LocalOnlyGuard.requireLocal("STT", URI.create("http://192.168.1.50:8081")))
                .hasMessageContaining("localhost");
    }

    @Test
    void googleGeminiOnlyWithExplicitOptIn() {
        URI gemini = URI.create("https://generativelanguage.googleapis.com/v1beta/openai/");
        assertThat(LocalOnlyGuard.requireLlmServer("LLM", gemini, true)).isEqualTo(gemini);
        // ohne Freigabe aus der .env bleibt Google eine gesperrte Internetadresse
        LocalOnlyGuard.setResolver(host -> new java.net.InetAddress[] {java.net.InetAddress.getByName("142.250.1.1")});
        try {
            assertThatThrownBy(() -> LocalOnlyGuard.requireLlmServer("LLM", gemini, false))
                    .hasMessageContaining("internet address");
            // die Freigabe gilt nur für Google, nicht für beliebige Internetadressen oder http
            assertThatThrownBy(() -> LocalOnlyGuard.requireLlmServer("LLM", URI.create("https://api.example.com/v1/"), true))
                    .hasMessageContaining("internet address");
            assertThatThrownBy(() -> LocalOnlyGuard.requireLlmServer("LLM",
                    URI.create("http://generativelanguage.googleapis.com/v1beta/openai/"), true))
                    .hasMessageContaining("internet address");
        } finally {
            LocalOnlyGuard.setResolver(java.net.InetAddress::getAllByName);
        }
    }
}
