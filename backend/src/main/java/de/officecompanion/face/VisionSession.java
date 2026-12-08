package de.officecompanion.face;

import de.officecompanion.dialog.FaceCapture;
import de.officecompanion.ws.protocol.ServerMessage;
import java.util.function.Consumer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Wertet die Kamerabilder einer Verbindung aus: Gesichter finden, verfolgen, identifizieren und
 * entscheiden, ob jemand vor dem Terminal steht.
 *
 * <p>Es wird immer nur das neueste Bild verarbeitet; kommt ein Bild, während noch gerechnet wird,
 * ersetzt es das wartende (keine Warteschlange, keine Verzögerung).
 *
 * <p>Datenschutz: Bilder werden nach der Auswertung verworfen, nie gespeichert und nie geloggt.
 */
public final class VisionSession implements AutoCloseable, FaceCapture {

    public interface Listener {
        void send(ServerMessage message);

        void onArrived(Identity identity);

        void onLeft();

        void onIdentityChanged(Identity identity);
    }

    private static final Logger log = LoggerFactory.getLogger(VisionSession.class);
    private static final int MAX_MESH_FACES = 3;

    private final FaceService faces;
    private final Listener listener;
    private final FaceTracker tracker;
    private final PresenceTracker presence;
    private final AtomicReference<byte[]> latest = new AtomicReference<>();
    private final Semaphore signal = new Semaphore(0);
    private final Thread worker;
    private volatile boolean running = true;
    private volatile boolean cameraOn = true;
    private boolean warnedOnce;
    private volatile Consumer<float[]> captureSink;
    private volatile boolean refreshRequested;
    private volatile int lastFaceCount;

    public VisionSession(FaceService faces, Listener listener) {
        this.faces = faces;
        this.listener = listener;
        var cfg = faces.config();
        this.tracker = new FaceTracker(cfg.reidentifyEvery().toNanos());
        this.presence = new PresenceTracker(cfg.arriveAfter().toNanos(), cfg.leaveTimeout().toNanos());
        this.worker = Thread.ofVirtual().name("vision").start(this::loop);
    }

    public void onFrame(byte[] jpeg) {
        if (!cameraOn || !faces.config().enabled() || !faces.isReady()) {
            return;
        }
        latest.set(jpeg);
        signal.release();
    }

    public void onCamera(boolean on) {
        cameraOn = on;
        if (!on) {
            latest.set(null);
            lastFaceCount = 0;
            synchronized (this) {
                tracker.reset();
                presence.reset();
            }
            listener.send(new ServerMessage.Faces(List.of(), 0));
            listener.send(new ServerMessage.Presence(false, null, false));
        }
    }

    private void loop() {
        while (running) {
            try {
                // Ohne Bilder wird nichts entschieden: "gegangen" gilt nur bei Bildern ohne Gesicht.
                signal.acquire();
                signal.drainPermits();
                byte[] jpeg = latest.getAndSet(null);
                if (jpeg != null) {
                    tick(jpeg);
                }
            } catch (InterruptedException e) {
                return;
            } catch (Exception e) {
                if (!warnedOnce) {
                    log.warn("Image analysis failed: {}", e.getMessage());
                    warnedOnce = true;
                }
            }
        }
    }

    private synchronized void tick(byte[] jpeg) throws Exception {
        long now = System.nanoTime();
        long t0 = now;
        RgbImage image = RgbImage.decodeJpeg(jpeg);
        int minSize = faces.config().minFaceSize();
        List<DetectedFace> detected = new ArrayList<>();
        for (DetectedFace f : faces.detect(image)) {
            if (f.width() >= minSize && f.height() >= minSize) {
                detected.add(f);
            }
        }
        if (refreshRequested) {
            refreshRequested = false;
            tracker.reset();
        }
        lastFaceCount = detected.size();
        Consumer<float[]> sink = captureSink;
        if (sink != null && detected.size() == 1) {
            // Kennenlernen (nur nach Einwilligung): Vektor an den Ablauf geben
            sink.accept(faces.embed(image, detected.getFirst()));
        }
        long tDetect = System.nanoTime();
        List<FaceTracker.Track> tracks = tracker.update(detected, now, face -> faces.identify(image, face));
        long tIdentify = System.nanoTime();

        var boxes = new ArrayList<ServerMessage.FaceBox>(tracks.size());
        int meshes = 0;
        for (FaceTracker.Track t : tracks) {
            float[] b = t.box();
            float[] lm = relative(t.landmarks(), image);
            // Gesichtsnetz (478 Punkte) für jedes Gesicht im Bild – nur für die Anzeige, wird nicht gespeichert.
            // Netz nur für die größten Gesichter (Liste ist nach Größe sortiert) – hält die Rechenzeit begrenzt.
            float[] mesh = meshes++ < MAX_MESH_FACES ? relative(faces.mesh(image, b, t.landmarks()), image) : null;
            boxes.add(new ServerMessage.FaceBox(t.id(),
                    clamp(b[0] / image.width()), clamp(b[1] / image.height()),
                    clamp((b[2] - b[0]) / image.width()), clamp((b[3] - b[1]) / image.height()),
                    lm, mesh, t.score(), t.identity().label(), t.identity().known(), t.identity().similarity()));
        }
        long end = System.nanoTime();
        long ms = (end - t0) / 1_000_000;
        if (log.isDebugEnabled()) {
            log.debug("Frame {}x{}: {} faces, detect {} ms, identify {} ms, mesh {} ms", image.width(), image.height(),
                    tracks.size(), (tDetect - t0) / 1_000_000, (tIdentify - tDetect) / 1_000_000, (end - tIdentify) / 1_000_000);
        }
        listener.send(new ServerMessage.Faces(boxes, ms));
        handle(presence.update(tracks.isEmpty() ? null : tracks.getFirst().identity(), now));
    }

    private void handle(PresenceTracker.Event event) {
        switch (event) {
            case null -> {
            }
            case PresenceTracker.Event.Arrived a -> {
                listener.send(new ServerMessage.Presence(true, a.identity().label(), a.identity().known()));
                listener.onArrived(a.identity());
            }
            case PresenceTracker.Event.IdentityChanged c -> {
                listener.send(new ServerMessage.Presence(true, c.identity().label(), c.identity().known()));
                listener.onIdentityChanged(c.identity());
            }
            case PresenceTracker.Event.Left ignored -> {
                listener.send(new ServerMessage.Presence(false, null, false));
                listener.onLeft();
            }
        }
    }

    @Override
    public void startCapture(Consumer<float[]> sink) {
        captureSink = sink;
    }

    @Override
    public void stopCapture() {
        captureSink = null;
    }

    @Override
    public void refreshIdentities() {
        refreshRequested = true;
    }

    @Override
    public boolean singleFaceVisible() {
        return cameraOn && lastFaceCount == 1;
    }

    /** Bildkoordinaten → relativ 0..1, auf 4 Stellen gerundet (kürzere Nachrichten). */
    private static float[] relative(float[] points, RgbImage image) {
        if (points == null) {
            return null;
        }
        float[] out = new float[points.length];
        for (int i = 0; i < points.length; i++) {
            float v = clamp(points[i] / (i % 2 == 0 ? image.width() : image.height()));
            out[i] = Math.round(v * 10000f) / 10000f;
        }
        return out;
    }

    private static float clamp(float v) {
        return Math.max(0f, Math.min(1f, v));
    }

    @Override
    public void close() {
        running = false;
        captureSink = null;
        worker.interrupt();
        latest.set(null);
    }
}
