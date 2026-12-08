package de.officecompanion.weather;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.stereotype.Component;

/**
 * Holt eine Adresse aus dem Internet – über die App (Electron), wenn sie verbunden ist.
 *
 * <p>Warum der Umweg: Am Arbeitsrechner geht alles über einen Firmen-Proxy, der eine Windows-Anmeldung
 * (Kerberos/NTLM) verlangt. Das Netzwerk von Electron (Chromium) kann das wie ein Browser, Java nicht.
 * Ohne verbundene App wird direkt abgefragt (z. B. zu Hause ohne Proxy).
 *
 * <p>Welche Adressen erlaubt sind, entscheidet der Aufrufer; die App prüft es zusätzlich (nur Open-Meteo).
 */
@Component
public class WebRelay {

    /** Die verbundene App: bekommt den Auftrag und antwortet später mit {@link #complete}. */
    public interface Frontend {
        void request(String id, String url);
    }

    record Response(int status, String body, String error) {
    }

    static final Duration TIMEOUT = Duration.ofSeconds(15);

    private final Map<String, CompletableFuture<Response>> pending = new ConcurrentHashMap<>();
    private final HttpClient direct = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NORMAL).build();
    private volatile Frontend frontend;

    public void attach(Frontend f) {
        frontend = f;
    }

    public void detach(Frontend f) {
        if (frontend == f) {
            frontend = null;
        }
    }

    /** Antwort der App auf einen Auftrag. */
    public void complete(String id, int status, String body, String error) {
        CompletableFuture<Response> future = id == null ? null : pending.remove(id);
        if (future != null) {
            future.complete(new Response(status, body, error));
        }
    }

    /** Liest die Adresse als Text; wirft bei Netzwerkfehlern oder HTTP-Status ≠ 200. */
    public String get(URI uri) throws IOException, InterruptedException {
        Frontend f = frontend;
        Response r = f != null ? viaApp(f, uri) : directly(uri);
        if (r.error() != null && !r.error().isBlank()) {
            throw new IOException(r.error());
        }
        if (r.status() != 200) {
            throw new IOException("HTTP " + r.status() + " from " + uri.getHost());
        }
        return r.body();
    }

    private Response viaApp(Frontend f, URI uri) throws IOException, InterruptedException {
        String id = UUID.randomUUID().toString();
        var future = new CompletableFuture<Response>();
        pending.put(id, future);
        try {
            f.request(id, uri.toString());
            return future.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new IOException("No answer from " + uri.getHost() + " (timeout)");
        } catch (ExecutionException e) {
            throw new IOException(e.getCause());
        } finally {
            pending.remove(id);
        }
    }

    private Response directly(URI uri) throws IOException, InterruptedException {
        HttpResponse<String> r = direct.send(HttpRequest.newBuilder(uri).timeout(TIMEOUT)
                .header("Accept", "application/json").GET().build(), HttpResponse.BodyHandlers.ofString());
        return new Response(r.statusCode(), r.body(), null);
    }
}
