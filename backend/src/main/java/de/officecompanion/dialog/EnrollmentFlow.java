package de.officecompanion.dialog;

import de.officecompanion.db.PersonRepository;
import de.officecompanion.face.ArcFaceEmbedder;
import de.officecompanion.face.Identity;
import de.officecompanion.ws.protocol.ServerMessage;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Kennenlernen mit Einwilligung: erklären → eindeutiges Ja → Name (mit Rückfrage) → Rolle →
 * Gesicht aus mehreren Blickwinkeln aufnehmen → speichern.
 *
 * <p>Bis zum letzten Schritt liegt alles nur im Arbeitsspeicher. Jede andere Antwort als ein eindeutiges
 * Ja, "Cancel", fehlende Gesichter oder eine Zeitüberschreitung brechen ab – dann wird nichts gespeichert.
 */
public final class EnrollmentFlow {

    public enum Stage {
        CONSENT,
        NAME,
        CONFIRM_NAME,
        ROLE,
        CAPTURE,
        DONE,
        ABORTED
    }

    interface Host {
        /** Sagt einen festen Text (Sprachausgabe + Chat). */
        void say(String text);

        void send(ServerMessage message);

        long save(String name, String role, PersonRepository.Consent consent, List<float[]> vectors);

        /** Ablauf beendet; bei Erfolg mit der neuen Identität. */
        void finished(Identity identity);
    }

    static final int SAMPLES = 8;
    static final long SAMPLE_SPACING_MS = 350;
    static final long CAPTURE_TIMEOUT_MS = 45_000;
    static final int MAX_ATTEMPTS = 3;

    /** Blickrichtungen und ab welcher Aufnahme sie gelten. */
    private static final String[][] STEPS = {
            {"0", "Please look straight into the camera."},
            {"2", "Now turn your head slightly to the left."},
            {"4", "And now slightly to the right."},
            {"6", "Now look up a little."},
            {"7", "And finally, look down a little."}
    };

    private final Host host;
    private final FaceCapture capture;
    private final ScheduledExecutorService scheduler;
    private final List<float[]> samples = new ArrayList<>();
    private Stage stage = Stage.CONSENT;
    private String consentAnswer;
    private Instant consentAt;
    private String name = "";
    private String role = "";
    private int attempts;
    private long lastSampleMs;
    private int stepShown = -1;
    private ScheduledFuture<?> timeout;

    EnrollmentFlow(Host host, FaceCapture capture, ScheduledExecutorService scheduler) {
        this.host = host;
        this.capture = capture;
        this.scheduler = scheduler;
    }

    public synchronized Stage stage() {
        return stage;
    }

    public synchronized boolean active() {
        return stage != Stage.DONE && stage != Stage.ABORTED;
    }

    synchronized void start() {
        stage = Stage.CONSENT;
        update(null);
        host.say("I'd be happy to get to know you. " + ConsentNotice.TEXT + " " + ConsentNotice.QUESTION);
    }

    /** Gesprochene oder getippte Antwort. */
    synchronized void onText(String text) {
        if (!active()) {
            return;
        }
        if (Intents.classify(text) == Intents.Intent.CANCEL) {
            abort("Okay, cancelled. I haven't stored anything.");
            return;
        }
        switch (stage) {
            case CONSENT -> onConsent(Intents.isClearYes(text), text);
            case NAME -> {
                String n = Intents.extractName(text);
                if (n.isBlank()) {
                    retry("Sorry, I didn't catch that. What's your name?");
                    return;
                }
                name = n;
                stage = Stage.CONFIRM_NAME;
                update(null);
                host.say("I understood " + name + ". Is that right?");
            }
            case CONFIRM_NAME -> {
                if (Intents.isConfirmation(text)) {
                    stage = Stage.ROLE;
                    attempts = 0;
                    update(null);
                    host.say("Nice to meet you, " + name + ". What's your role here in the office?");
                } else {
                    stage = Stage.NAME;
                    retry("Then please tell me your name once more.");
                }
            }
            case ROLE -> {
                role = Intents.extractRole(text);
                startCapture();
            }
            default -> {
                // während der Aufnahme zählen nur "Cancel" (oben) und die Bilder
            }
        }
    }

    /** Ja/Nein über die Tasten in der Oberfläche. */
    synchronized void onConsentButton(boolean yes) {
        if (stage == Stage.CONSENT) {
            onConsent(yes, yes ? "Yes (button in the user interface)" : "No (button in the user interface)");
        }
    }

    private void onConsent(boolean yes, String answer) {
        if (!yes) {
            abort("Alright, then I won't store anything about you.");
            return;
        }
        consentAnswer = answer;
        consentAt = Instant.now();
        stage = Stage.NAME;
        update(null);
        host.say("Thank you! What's your name?");
    }

    private void retry(String question) {
        if (++attempts >= MAX_ATTEMPTS) {
            abort("That doesn't seem to work right now. I haven't stored anything – feel free to try again later.");
            return;
        }
        update(null);
        host.say(question);
    }

    private void startCapture() {
        stage = Stage.CAPTURE;
        samples.clear();
        stepShown = -1;
        update(STEPS[0][1]);
        host.say("Thanks. Now I'll memorize your face. " + STEPS[0][1]);
        stepShown = 0;
        capture.startCapture(this::onSample);
        timeout = scheduler.schedule(() -> {
            synchronized (this) {
                if (stage == Stage.CAPTURE) {
                    abort("I couldn't capture your face well enough, so I haven't stored anything. "
                            + "Please make sure you're the only one in the picture and try again.");
                }
            }
        }, CAPTURE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
    }

    /** Vektor aus einem Kamerabild mit genau einem Gesicht. */
    synchronized void onSample(float[] vector) {
        if (stage != Stage.CAPTURE) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastSampleMs < SAMPLE_SPACING_MS) {
            return;
        }
        // Gehört das Gesicht zur selben Person wie die erste Aufnahme? (Jemand anderes tritt ins Bild)
        if (!samples.isEmpty() && ArcFaceEmbedder.cosine(samples.getFirst(), vector) < 0.45f) {
            return;
        }
        lastSampleMs = now;
        samples.add(vector);
        int step = 0;
        for (int i = 0; i < STEPS.length; i++) {
            if (samples.size() >= Integer.parseInt(STEPS[i][0])) {
                step = i;
            }
        }
        if (samples.size() < SAMPLES && step != stepShown) {
            stepShown = step;
            host.say(STEPS[step][1]);
        }
        update(samples.size() < SAMPLES ? STEPS[step][1] : "Done!");
        if (samples.size() >= SAMPLES) {
            finish();
        }
    }

    private void finish() {
        capture.stopCapture();
        cancelTimeout();
        var consent = new PersonRepository.Consent(consentAt.toString(),
                ConsentNotice.TEXT + " " + ConsentNotice.QUESTION, consentAnswer, ConsentNotice.VERSION);
        long id = host.save(name, role, consent, List.copyOf(samples));
        wipe();
        stage = Stage.DONE;
        update(null);
        host.say("Thank you, " + name + "! From now on I'll recognize you.");
        host.finished(new Identity(true, id, name, 1f));
    }

    synchronized void abort(String message) {
        if (!active()) {
            return;
        }
        capture.stopCapture();
        cancelTimeout();
        wipe();
        stage = Stage.ABORTED;
        update(null);
        host.say(message);
        host.finished(null);
    }

    private void wipe() {
        samples.forEach(v -> Arrays.fill(v, 0f));
        samples.clear();
    }

    private void cancelTimeout() {
        if (timeout != null) {
            timeout.cancel(false);
            timeout = null;
        }
    }

    private void update(String instruction) {
        host.send(new ServerMessage.Enrollment(stage.name().toLowerCase(), instruction, samples.size(), SAMPLES,
                stage == Stage.CONSENT ? ConsentNotice.TEXT : null, name, role));
    }
}
