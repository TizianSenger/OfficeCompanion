package de.officecompanion.demo;

import de.officecompanion.config.OfficeCompanionProperties;
import de.officecompanion.face.Identity;
import de.officecompanion.face.KnownFaces;
import de.officecompanion.face.PresenceTracker;
import de.officecompanion.face.Vision;
import de.officecompanion.face.VisionSession;
import de.officecompanion.ws.protocol.ServerMessage;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Simulierte Kamera für den Demo-Modus: eine Person geht ins Bild, schaut her, spricht (der Mund bewegt
 * sich zur Stimme), dreht beim Kennenlernen den Kopf und geht wieder.
 *
 * <p>Echt ist alles dahinter: Ankunft und Gehen entscheidet der {@link PresenceTracker}, erkannt wird über
 * die gespeicherten Gesichtsvektoren ({@link KnownFaces}), beim Kennenlernen werden Vektoren gespeichert.
 * Statt eines Kamerabilds liefert die Simulation einen festen synthetischen Merkmalsvektor (mit etwas
 * Rauschen, wie bei echten Aufnahmen) – es gibt kein Foto und kein echtes Gesicht.
 */
final class DemoVision implements Vision {

    private static final Logger log = LoggerFactory.getLogger(DemoVision.class);
    private static final long FRAME_MS = 66;
    private static final int FPS = 15;
    private static final float FACE_WIDTH = 185f;
    private static final float CENTER_X = DemoFace.WIDTH / 2f;
    private static final float CENTER_Y = DemoFace.HEIGHT * 0.47f;
    private static final float OUTSIDE_LEFT = -180f;
    private static final float OUTSIDE_RIGHT = DemoFace.WIDTH + 180f;
    private static final long WALK_NANOS = 2_200_000_000L;
    private static final long SAMPLE_GAP_NANOS = 900_000_000L;
    private static final long SETTLE_NANOS = 450_000_000L;
    private static final int EMBEDDING_SIZE = 512;
    private static final float NOISE = 0.5f;

    private final KnownFaces knownFaces;
    private final OfficeCompanionProperties.Face config;
    private final VisionSession.Listener listener;
    private final PresenceTracker presence;
    private final float[] person = normalize(gaussian(new Random(20261208L), 1f));
    private final Random random = new Random();
    private final Thread worker;
    private volatile boolean running = true;

    // Bewegung (synchronized)
    private float fromX = OUTSIDE_LEFT;
    private float toX = OUTSIDE_LEFT;
    private long walkStart;
    private float yawTarget;
    private float pitchTarget;
    private float yaw;
    private float pitch;
    private long settledSince;
    private float[] speech;
    private long speechStart;
    private float speechRate = 1f;
    private float mouth;
    private long nextBlink;
    private long blinkStart = -1;

    // nur im Worker-Thread
    private int track;
    private boolean wasVisible;
    private Identity identity = Identity.GUEST;
    private long lastIdentify;
    private long lastSample;
    private long lastTick = System.nanoTime();
    private float score;

    private volatile boolean refresh;
    private volatile boolean visible;
    /** Der Assistent spricht gerade (z. B. die Anweisung "turn your head …"): erst danach aufnehmen. */
    private volatile boolean captureHold;
    private volatile Consumer<float[]> captureSink;

    DemoVision(KnownFaces knownFaces, OfficeCompanionProperties.Face config, VisionSession.Listener listener) {
        this.knownFaces = knownFaces;
        this.config = config;
        this.listener = listener;
        this.presence = new PresenceTracker(config.arriveAfter().toNanos(), config.leaveTimeout().toNanos());
        this.worker = Thread.ofVirtual().name("demo-vision").start(this::loop);
    }

    // ---- Steuerung durch das Drehbuch -----------------------------------------------------------

    /** Die Person kommt von der Seite ins Bild und bleibt vor dem Terminal stehen. */
    synchronized void enter() {
        walk(OUTSIDE_LEFT, CENTER_X);
    }

    /** Die Person geht zur anderen Seite aus dem Bild. */
    synchronized void leave() {
        walk(currentX(System.nanoTime()), OUTSIDE_RIGHT);
    }

    /** Anweisung beim Kennenlernen ("turn your head to the left" …) → Kopfhaltung. */
    synchronized void setInstruction(String instruction) {
        String s = instruction == null ? "" : instruction.toLowerCase(Locale.ENGLISH);
        float newYaw = s.contains("left") ? 24f : s.contains("right") ? -24f : 0f;
        float newPitch = s.contains(" up") ? 16f : s.contains("down") ? -16f : 0f;
        if (newYaw != yawTarget || newPitch != pitchTarget) {
            yawTarget = newYaw;
            pitchTarget = newPitch;
            settledSince = Long.MAX_VALUE;
        }
    }

    /** Lautstärkeverlauf der Stimme (15 Werte pro Sekunde) – bewegt den Mund. */
    synchronized void speak(float[] envelope, float rate) {
        speech = envelope;
        speechRate = rate;
        speechStart = System.nanoTime();
    }

    boolean visible() {
        return visible;
    }

    /** Wie eine echte Person: erst zuhören, dann stillhalten – solange der Assistent spricht, keine Aufnahme. */
    void holdCapture(boolean hold) {
        captureHold = hold;
    }

    private void walk(float from, float to) {
        fromX = from;
        toX = to;
        walkStart = System.nanoTime();
    }

    private float walkProgress(long now) {
        return Math.min(1f, (now - walkStart) / (float) WALK_NANOS);
    }

    private float currentX(long now) {
        float t = walkProgress(now);
        float eased = t < 0.5f ? 2 * t * t : 1 - (float) Math.pow(-2 * t + 2, 2) / 2;
        return fromX + (toX - fromX) * eased;
    }

    // ---- Bildschleife -------------------------------------------------------------------------

    private void loop() {
        while (running) {
            try {
                long start = System.nanoTime();
                tick(start);
                long rest = FRAME_MS - (System.nanoTime() - start) / 1_000_000;
                if (rest > 0) {
                    Thread.sleep(rest);
                }
            } catch (InterruptedException e) {
                return;
            } catch (RuntimeException e) {
                log.warn("Demo vision failed: {}", e.getMessage());
            }
        }
    }

    private void tick(long now) {
        float dt = Math.min(0.2f, (now - lastTick) / 1e9f);
        lastTick = now;
        DemoFace.Pose pose;
        boolean settled;
        synchronized (this) {
            pose = pose(now, dt);
            settled = Math.abs(yaw - yawTarget) < 3f && Math.abs(pitch - pitchTarget) < 3f;
            if (!settled) {
                settledSince = Long.MAX_VALUE;
            } else if (settledSince == Long.MAX_VALUE) {
                settledSince = now;
            }
            settled = settled && now - settledSince >= SETTLE_NANOS;
        }
        // "Erkannt" wird ein Gesicht, wenn es größtenteils im Bild ist.
        boolean vis = pose.cx() > FACE_WIDTH * 0.3f && pose.cx() < DemoFace.WIDTH - FACE_WIDTH * 0.3f;
        visible = vis;
        if (vis && !wasVisible) {
            track++;
            lastIdentify = 0;
            score = 0.84f + random.nextFloat() * 0.08f;
        }
        if (vis) {
            if (refresh || lastIdentify == 0 || now - lastIdentify >= config.reidentifyEvery().toNanos()) {
                refresh = false;
                lastIdentify = now;
                identity = identify();
            }
            Consumer<float[]> sink = captureSink;
            if (sink != null && settled && !captureHold && now - lastSample >= SAMPLE_GAP_NANOS) {
                lastSample = now;
                sink.accept(sample());
            }
            DemoFace.Projection p = DemoFace.project(pose);
            float[] b = p.box();
            listener.send(new ServerMessage.Faces(List.of(new ServerMessage.FaceBox(track,
                    b[0] / DemoFace.WIDTH, b[1] / DemoFace.HEIGHT,
                    (b[2] - b[0]) / DemoFace.WIDTH, (b[3] - b[1]) / DemoFace.HEIGHT,
                    relative(p.fivePoints()), relative(p.mesh()), score,
                    identity.label(), identity.known(), identity.similarity())), 0));
        } else if (wasVisible) {
            listener.send(new ServerMessage.Faces(List.of(), 0));
        }
        wasVisible = vis;
        handle(presence.update(vis ? identity : null, now));
    }

    /** Kopfhaltung für dieses Bild: Gehen, Anweisung, leichtes Wiegen, Mund, Blinzeln. */
    private DemoFace.Pose pose(long now, float dt) {
        float time = now / 1e9f;
        float k = 1f - (float) Math.exp(-dt * 4f);
        yaw += (yawTarget - yaw) * k;
        pitch += (pitchTarget - pitch) * k;

        float x = currentX(now);
        float progress = walkProgress(now);
        float direction = Math.signum(toX - fromX);
        boolean leaving = toX == OUTSIDE_RIGHT;
        // Beim Ankommen schaut die Person zunehmend zum Terminal, beim Gehen in Gehrichtung.
        float walkYaw = progress >= 1f ? 0f : direction * 32f * (leaving ? Math.min(1f, progress * 3f) : 1f - progress);
        float bob = progress >= 1f ? 0f : 4f * (float) Math.sin(progress * Math.PI * 7);

        float swayYaw = 4f * (float) Math.sin(time * 0.6) + 1.5f * (float) Math.sin(time * 1.3);
        float swayPitch = 2f * (float) Math.sin(time * 0.45);
        float roll = 2f * (float) Math.sin(time * 0.33);

        float target = 0f;
        if (speech != null) {
            int idx = (int) ((now - speechStart) / 1e9f * FPS * speechRate);
            if (idx >= 0 && idx < speech.length) {
                target = speech[idx];
            } else if (idx >= speech.length) {
                speech = null;
            }
        }
        mouth += (target - mouth) * 0.55f;

        if (now >= nextBlink) {
            blinkStart = now;
            nextBlink = now + 2_500_000_000L + (long) (random.nextFloat() * 3_000_000_000L);
        }
        float blink = 0f;
        if (blinkStart >= 0) {
            float b = (now - blinkStart) / 1e9f / 0.16f;
            blink = b >= 1f ? 0f : 1f - Math.abs(2f * b - 1f);
        }
        return new DemoFace.Pose(x, CENTER_Y + bob, FACE_WIDTH, yaw + swayYaw + walkYaw, pitch + swayPitch, roll,
                mouth, blink);
    }

    private Identity identify() {
        try {
            return knownFaces.match(sample(), config.matchThreshold()).orElse(Identity.GUEST);
        } catch (RuntimeException e) {
            log.warn("Demo: matching failed: {}", e.getMessage());
            return Identity.GUEST;
        }
    }

    /** Merkmalsvektor einer "Aufnahme": die simulierte Person plus etwas Rauschen. */
    private float[] sample() {
        float[] noise = gaussian(random, NOISE / (float) Math.sqrt(EMBEDDING_SIZE));
        for (int i = 0; i < noise.length; i++) {
            noise[i] += person[i];
        }
        return normalize(noise);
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

    // ---- Vision / FaceCapture -----------------------------------------------------------------

    @Override
    public void onFrame(byte[] jpeg) {
        // Im Demo-Modus gibt es keine Kamerabilder.
    }

    @Override
    public void onCamera(boolean on) {
        // Die simulierte Kamera ist immer an.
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
        refresh = true;
    }

    @Override
    public boolean singleFaceVisible() {
        return visible;
    }

    @Override
    public void close() {
        running = false;
        captureSink = null;
        worker.interrupt();
    }

    // ---- Hilfen -------------------------------------------------------------------------------

    private static float[] relative(float[] points) {
        float[] out = new float[points.length];
        for (int i = 0; i < points.length; i++) {
            float v = points[i] / (i % 2 == 0 ? DemoFace.WIDTH : DemoFace.HEIGHT);
            out[i] = Math.round(v * 10000f) / 10000f;
        }
        return out;
    }

    private static float[] gaussian(Random random, float sigma) {
        float[] v = new float[EMBEDDING_SIZE];
        for (int i = 0; i < v.length; i++) {
            v[i] = (float) random.nextGaussian() * sigma;
        }
        return v;
    }

    private static float[] normalize(float[] v) {
        double sum = 0;
        for (float x : v) {
            sum += x * x;
        }
        float n = (float) Math.sqrt(sum);
        for (int i = 0; i < v.length; i++) {
            v[i] /= n;
        }
        return v;
    }
}
