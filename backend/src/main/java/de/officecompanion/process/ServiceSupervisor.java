package de.officecompanion.process;

import de.officecompanion.config.LocalOnlyGuard;
import de.officecompanion.config.OfficeCompanionProperties;
import de.officecompanion.face.FaceService;
import de.officecompanion.llm.LlmClient;
import de.officecompanion.tts.TtsEngine;
import jakarta.annotation.PreDestroy;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Startet beim Hochfahren die lokalen Dienste (whisper-server, Piper), soweit sie nicht schon laufen,
 * prüft das LLM und wärmt alles vor, damit die erste Antwort schnell kommt.
 */
@Component
public class ServiceSupervisor {

    public static final String LLM = "llm";
    public static final String STT = "stt";
    public static final String TTS = "tts";
    public static final String FACE = "face";

    private static final Logger log = LoggerFactory.getLogger(ServiceSupervisor.class);

    private final OfficeCompanionProperties props;
    private final HttpClient http;
    private final LlmClient llm;
    private final TtsEngine tts;
    private final FaceService faces;
    private final ApplicationEventPublisher events;
    private final Map<String, ServiceStatus> status = new LinkedHashMap<>();
    private final List<ManagedProcess> processes = new CopyOnWriteArrayList<>();

    private final boolean autostart;

    public ServiceSupervisor(OfficeCompanionProperties props, HttpClient http, LlmClient llm, TtsEngine tts,
                             FaceService faces, ApplicationEventPublisher events,
                             @Value("${officecompanion.services.autostart:true}") boolean autostart,
                             @Value("${OC_CLOUD_LLM:false}") boolean cloudLlm) {
        this.autostart = autostart;
        this.props = props;
        this.http = http;
        this.llm = llm;
        this.tts = tts;
        this.faces = faces;
        this.events = events;
        LocalOnlyGuard.requireLlmServer("The LLM server", props.llm().baseUrl(), cloudLlm);
        if (LocalOnlyGuard.isGoogleGemini(props.llm().baseUrl()) && cloudLlm) {
            log.warn("Language model in the cloud (Google Gemini, {}): conversations leave this computer. "
                    + "For testing and demos only.", props.llm().model());
        }
        LocalOnlyGuard.requireLocal("The STT server", props.stt().baseUrl());
        LocalOnlyGuard.requireLocal("The Piper server", props.tts().piper().baseUrl());
        LocalOnlyGuard.requireLocalNetwork("The Kokoro server", props.tts().kokoro().baseUrl());
        status.put(LLM, new ServiceStatus(LLM, ServiceStatus.State.STARTING, props.llm().model()));
        status.put(STT, new ServiceStatus(STT, ServiceStatus.State.STARTING, "whisper.cpp"));
        status.put(TTS, new ServiceStatus(TTS, ServiceStatus.State.STARTING, tts.name()));
        status.put(FACE, props.face().enabled()
                ? new ServiceStatus(FACE, ServiceStatus.State.STARTING, "SCRFD + ArcFace")
                : new ServiceStatus(FACE, ServiceStatus.State.ERROR, "disabled (face.enabled)"));
    }

    @EventListener(ApplicationReadyEvent.class)
    public void startAll() {
        if (!autostart) {
            return;
        }
        killLeftovers();
        Thread.ofVirtual().name("start-llm").start(() -> run(LLM, this::startLlm));
        Thread.ofVirtual().name("start-stt").start(() -> run(STT, this::startStt));
        Thread.ofVirtual().name("start-tts").start(() -> run(TTS, this::startTts));
        if (props.face().enabled()) {
            Thread.ofVirtual().name("start-face").start(() -> run(FACE, faces::start));
        }
    }

    public synchronized List<ServiceStatus> statuses() {
        return new ArrayList<>(status.values());
    }

    public synchronized boolean isReady(String name) {
        return status.get(name).state() == ServiceStatus.State.READY;
    }

    private interface Starter {
        String start() throws Exception;
    }

    private void run(String name, Starter starter) {
        try {
            String detail = starter.start();
            update(name, ServiceStatus.State.READY, detail);
            log.info("Service {} ready: {}", name, detail);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.error("Service {} not available: {}", name, e.getMessage());
            update(name, ServiceStatus.State.ERROR, e.getMessage());
        }
    }

    private void update(String name, ServiceStatus.State state, String detail) {
        List<ServiceStatus> snapshot;
        synchronized (this) {
            status.put(name, new ServiceStatus(name, state, detail));
            snapshot = new ArrayList<>(status.values());
        }
        events.publishEvent(new ServiceStatusChanged(snapshot));
    }

    private String startLlm() throws Exception {
        long t0 = System.nanoTime();
        llm.warmUp();
        return props.llm().model() + " loaded (" + (System.nanoTime() - t0) / 1_000_000 + " ms)";
    }

    private String startStt() throws Exception {
        var stt = props.stt();
        URI health = stt.baseUrl().resolve("/health");
        if (ManagedProcess.isHealthy(http, health)) {
            return "whisper.cpp already running";
        }
        if (!stt.manageProcess()) {
            throw new IllegalStateException("whisper-server not reachable at " + stt.baseUrl());
        }
        Path exe = props.toolsDir().resolve("whisper").resolve("whisper-server.exe");
        Path model = props.modelsDir().resolve("whisper").resolve(stt.modelFile());
        requireFile(exe, "whisper-server");
        requireFile(model, "Whisper model");
        var process = new ManagedProcess("whisper-server", List.of(
                exe.toString(),
                "-m", model.toString(),
                "--host", stt.baseUrl().getHost(),
                "--port", String.valueOf(stt.baseUrl().getPort()),
                "-l", stt.language(),
                "-t", String.valueOf(stt.threads()),
                "-sns",   // keine Nicht-Sprach-Tokens ([Musik] usw.)
                "-nt"),   // keine Zeitstempel
                exe.getParent(), Map.of(), health);
        process.start();
        processes.add(process);
        process.awaitReady(http, stt.startTimeout());
        return "whisper.cpp · " + stt.modelFile();
    }

    private String startTts() throws Exception {
        if ("piper".equalsIgnoreCase(props.tts().engine())) {
            startPiperProcess();
        }
        long t0 = System.nanoTime();
        tts.warmUp();
        return tts.name() + " (warm-up " + (System.nanoTime() - t0) / 1_000_000 + " ms)";
    }

    private void startPiperProcess() throws Exception {
        var piper = props.tts().piper();
        URI health = piper.baseUrl().resolve("/health");
        if (ManagedProcess.isHealthy(http, health)) {
            return;
        }
        if (!piper.manageProcess()) {
            throw new IllegalStateException("Piper not reachable at " + piper.baseUrl());
        }
        Path python = props.toolsDir().resolve("piper-venv").resolve("Scripts").resolve("python.exe");
        Path voice = props.modelsDir().resolve("piper").resolve(piper.voice() + ".onnx");
        requireFile(python, "Piper (Python environment)");
        requireFile(voice, "Piper voice");
        var process = new ManagedProcess("piper", List.of(
                python.toString(), "-m", "piper.http_server",
                "--host", piper.baseUrl().getHost(),
                "--port", String.valueOf(piper.baseUrl().getPort()),
                "-m", voice.toString(),
                "--data-dir", voice.getParent().toString(),
                "--length-scale", String.valueOf(piper.lengthScale())),
                voice.getParent(),
                // Kein Nachladen aus dem Internet zur Laufzeit.
                Map.of("HF_HUB_OFFLINE", "1", "PYTHONUNBUFFERED", "1", "PYTHONWARNINGS", "ignore"),
                health);
        process.start();
        processes.add(process);
        process.awaitReady(http, piper.startTimeout());
    }

    /**
     * Beendet Prozesse aus dem eigenen tools-Ordner, die von einem früheren, abgestürzten Lauf übrig sind.
     * Sie würden sonst als "läuft bereits" übernommen und beim Beenden nie gestoppt.
     */
    private void killLeftovers() {
        Path tools = props.toolsDir();
        long self = ProcessHandle.current().pid();
        ProcessHandle.allProcesses()
                .filter(p -> p.pid() != self)
                .filter(p -> p.info().command().map(c -> Path.of(c).toAbsolutePath().startsWith(tools)).orElse(false))
                .forEach(p -> {
                    log.info("Stopping leftover process {} ({})", p.pid(), p.info().command().orElse("?"));
                    p.destroyForcibly();
                    p.onExit().completeOnTimeout(p, 3, java.util.concurrent.TimeUnit.SECONDS).join();
                });
    }

    private static void requireFile(Path file, String what) {
        if (!Files.isRegularFile(file)) {
            throw new IllegalStateException(what + " missing: " + file + " – please run start.bat, it downloads it.");
        }
    }

    @PreDestroy
    public void stopAll() {
        processes.forEach(ManagedProcess::close);
        processes.clear();
    }
}
