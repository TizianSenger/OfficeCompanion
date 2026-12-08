package de.officecompanion.process;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Ein externer lokaler Dienst (whisper-server, Piper), den das Backend selbst startet und beim
 * Beenden wieder stoppt.
 *
 * <p>Datenschutz: Die Ausgabe des Prozesses wird nur bis zur Betriebsbereitschaft im Speicher
 * gehalten (für Fehlermeldungen beim Start) und danach verworfen. Sie wird nie in Dateien geschrieben.
 */
public final class ManagedProcess implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(ManagedProcess.class);
    private static final int KEPT_LINES = 40;

    private final String name;
    private final List<String> command;
    private final Path workDir;
    private final Map<String, String> environment;
    private final URI healthUrl;
    private final Deque<String> startupOutput = new ArrayDeque<>();
    private volatile boolean ready;
    private Process process;

    public ManagedProcess(String name, List<String> command, Path workDir, Map<String, String> environment, URI healthUrl) {
        this.name = name;
        this.command = List.copyOf(command);
        this.workDir = workDir;
        this.environment = Map.copyOf(environment);
        this.healthUrl = healthUrl;
    }

    public String name() {
        return name;
    }

    public synchronized void start() throws IOException {
        var builder = new ProcessBuilder(command).redirectErrorStream(true);
        if (workDir != null) {
            builder.directory(workDir.toFile());
        }
        // Geheimnisse des Backends nicht an fremde Prozesse weitergeben
        builder.environment().remove("OC_DB_KEY");
        builder.environment().remove("OC_CONTROL_TOKEN");
        builder.environment().putAll(environment);
        process = builder.start();
        log.info("{} gestartet (PID {})", name, process.pid());
        Thread.ofVirtual().name(name + "-output").start(this::drainOutput);
    }

    private void drainOutput() {
        try (var reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!ready) {
                    synchronized (startupOutput) {
                        startupOutput.addLast(line);
                        if (startupOutput.size() > KEPT_LINES) {
                            startupOutput.removeFirst();
                        }
                    }
                }
            }
        } catch (IOException ignored) {
            // Prozess beendet
        }
    }

    /** Wartet, bis der Health-Endpunkt antwortet. Wirft eine Ausnahme, wenn der Prozess vorher endet. */
    public void awaitReady(HttpClient http, Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (!process.isAlive()) {
                throw new IllegalStateException(name + " hat sich beim Start beendet (Exit-Code "
                        + process.exitValue() + "):\n" + startupOutputText());
            }
            if (isHealthy(http, healthUrl)) {
                ready = true;
                synchronized (startupOutput) {
                    startupOutput.clear();
                }
                return;
            }
            Thread.sleep(250);
        }
        throw new IllegalStateException(name + " war nach " + timeout.toSeconds() + " s nicht bereit:\n" + startupOutputText());
    }

    public boolean isAlive() {
        return process != null && process.isAlive();
    }

    private String startupOutputText() {
        synchronized (startupOutput) {
            return String.join("\n", startupOutput);
        }
    }

    public static boolean isHealthy(HttpClient http, URI url) {
        try {
            var request = HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(2)).GET().build();
            return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode() == 200;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    @Override
    public synchronized void close() {
        if (process == null || !process.isAlive()) {
            return;
        }
        // Erst Kindprozesse, dann den Prozess selbst (Python-venv startet z. B. einen Unterprozess).
        process.descendants().forEach(ProcessHandle::destroy);
        process.destroy();
        try {
            if (!process.waitFor(3, TimeUnit.SECONDS)) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
        }
        log.info("{} beendet", name);
    }
}
