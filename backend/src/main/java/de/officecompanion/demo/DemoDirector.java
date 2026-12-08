package de.officecompanion.demo;

import de.officecompanion.dialog.Activity;
import de.officecompanion.dialog.ConversationSession;
import de.officecompanion.process.ServiceSupervisor;
import de.officecompanion.tts.TtsEngine;
import de.officecompanion.ws.protocol.ServerMessage;
import java.time.Duration;
import java.util.Base64;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Drehbuch des Demo-Modus: Eine Besucherin (Alex) kommt, fragt nach dem Wetter und nach einem Vergleich,
 * lässt sich kennenlernen, geht, kommt wieder, wird erkannt, fragt, was gespeichert ist, und lässt alles
 * löschen. Danach beginnt die Demo von vorn.
 *
 * <p>Die Sätze der Besucherin werden mit der Sprachausgabe erzeugt, in der App hörbar abgespielt und dann
 * wie eine Mikrofon-Äußerung an das Gespräch gegeben – sie laufen also durch die echte Spracherkennung,
 * das echte Sprachmodell und die echten Werkzeuge. Weiter geht es jeweils, wenn der Assistent fertig ist.
 */
final class DemoDirector implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(DemoDirector.class);
    /** Die Besucherin spricht etwas schneller und höher als der Assistent (gleiche Stimme). */
    static final float VISITOR_RATE = 1.1f;
    private static final long TURN_TIMEOUT_MS = 150_000;
    private static final long IDLE_STABLE_MS = 1_500;
    private static final int ENVELOPE_FPS = 15;

    private final ConversationSession conversation;
    private final DemoVision vision;
    private final Consumer<ServerMessage> client;
    private final TtsEngine tts;
    private final Predicate<String> ready;
    private final Duration greetCooldown;
    private final Thread thread;
    private volatile boolean running = true;

    // beobachtet aus den Nachrichten an die App
    private volatile Activity activity = Activity.IDLE;
    private volatile long activityChangedNanos = System.nanoTime();
    private volatile boolean present;
    private volatile String enrollmentStage;

    DemoDirector(ConversationSession conversation, DemoVision vision, Consumer<ServerMessage> client, TtsEngine tts,
                 Predicate<String> ready, Duration greetCooldown) {
        this.conversation = conversation;
        this.vision = vision;
        this.client = client;
        this.tts = tts;
        this.ready = ready;
        this.greetCooldown = greetCooldown;
        this.thread = Thread.ofVirtual().name("demo-director").start(this::run);
    }

    /** Jede Nachricht an die App läuft hier durch: so weiß das Drehbuch, wann der Assistent fertig ist. */
    void observe(ServerMessage message) {
        switch (message) {
            case ServerMessage.Status s -> {
                if (s.activity() != activity) {
                    activity = s.activity();
                    activityChangedNanos = System.nanoTime();
                }
                vision.holdCapture(s.activity() == Activity.SPEAKING);
            }
            case ServerMessage.Presence p -> present = p.present();
            case ServerMessage.Enrollment e -> {
                enrollmentStage = e.stage();
                vision.setInstruction("capture".equals(e.stage()) ? e.instruction() : null);
            }
            default -> {
            }
        }
    }

    private void run() {
        while (running) {
            try {
                script();
            } catch (InterruptedException e) {
                return;
            } catch (Exception e) {
                log.warn("Demo step failed: {}", e.getMessage());
                caption("Demo interrupted (" + e.getMessage() + ") – starting over in a moment.");
                vision.leave();
                try {
                    Thread.sleep(15_000);
                } catch (InterruptedException ie) {
                    return;
                }
            }
        }
    }

    private void script() throws Exception {
        awaitServices();
        Thread.sleep(2_000);

        caption("1/9 · A visitor walks up. The camera finds a face – a guest: nothing is stored.");
        vision.enter();
        awaitPresence(true);
        long firstArrival = System.nanoTime();
        awaitAnswer();
        Thread.sleep(1_000);

        caption("2/9 · Speech recognition → language model → weather tool. The weather card appears on the stage.");
        visitor("Hi! What's the weather like today?");

        caption("3/9 · Numbers and comparisons become a chart on the stage.");
        visitor("Can you compare the populations of Berlin, Hamburg, Munich and Cologne?");
        Thread.sleep(2_500);

        caption("4/9 · Getting to know someone – only after a clear yes.");
        visitor("Get to know me.");
        visitor("Yes.");
        visitor("My name is Alex.");
        visitor("Yes, that's right.");

        caption("5/9 · The face is memorized from five angles – as feature vectors, never as photos.");
        visitor("I'm a software developer.");
        awaitEnrollmentEnd();
        awaitIdle();

        caption("6/9 · Alex is known now, so the assistant may remember things for Alex.");
        visitor("Please remember that I take my coffee with oat milk.");
        visitor("Thanks, see you later!");

        caption("7/9 · Alex leaves. The conversation is summarized and stored – only for Alex.");
        vision.leave();
        awaitPresence(false);
        // Begrüßt wird höchstens alle greet-cooldown: so lange "später" warten, damit Alex begrüßt wird.
        long waitMs = (firstArrival + greetCooldown.toNanos() - System.nanoTime()) / 1_000_000 + 3_000;
        if (waitMs > 5_000) {
            caption("7/9 · Alex leaves. A little later … (" + Math.round(waitMs / 1000.0) + " s)");
            Thread.sleep(waitMs);
        } else {
            Thread.sleep(5_000);
        }

        caption("8/9 · Alex comes back – and is recognized by the face.");
        vision.enter();
        awaitPresence(true);
        awaitAnswer();
        Thread.sleep(1_000);

        caption("9/9 · Everyone can ask what is stored about them …");
        visitor("What do you know about me?");
        Thread.sleep(5_000);

        caption("9/9 · … and have it deleted completely.");
        visitor("Forget me.");
        visitor("Yes.");
        Thread.sleep(2_000);

        caption("End of the demo – Alex is a guest again, nothing is stored. The demo starts over in a moment.");
        vision.leave();
        awaitPresence(false);
        Thread.sleep(12_000);
    }

    /** Die Besucherin sagt einen Satz; danach warten, bis der Assistent fertig geantwortet hat. */
    private void visitor(String text) throws Exception {
        byte[] wav = tts.synthesizeWav(text);
        DemoAudio audio = DemoAudio.parseWav(wav);
        client.accept(new ServerMessage.DemoSpeech(text, Base64.getEncoder().encodeToString(wav), VISITOR_RATE));
        vision.speak(audio.envelope(ENVELOPE_FPS), VISITOR_RATE);
        conversation.onSpeechStart();
        Thread.sleep((long) (audio.durationMs() / VISITOR_RATE) + 300);
        conversation.onUtterance(audio.pcm16k());
        awaitIdle();
        Thread.sleep(1_200);
    }

    private void caption(String text) {
        log.info("Demo: {}", text);
        client.accept(new ServerMessage.Demo(text));
    }

    private void awaitServices() throws InterruptedException {
        boolean shown = false;
        while (!(ready.test(ServiceSupervisor.STT) && ready.test(ServiceSupervisor.TTS) && ready.test(ServiceSupervisor.LLM))) {
            if (!shown) {
                caption("Demo mode · waiting for speech recognition, language model and speech output …");
                shown = true;
            }
            Thread.sleep(500);
        }
    }

    private void awaitPresence(boolean expected) throws InterruptedException {
        long deadline = System.nanoTime() + 30_000_000_000L;
        while (present != expected && System.nanoTime() < deadline) {
            Thread.sleep(100);
        }
    }

    /** Nach dem Ankommen: Die Begrüßung startet kurz danach – erst auf ihren Beginn warten, dann aufs Ende. */
    private void awaitAnswer() throws InterruptedException {
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (activity == Activity.IDLE && System.nanoTime() < deadline) {
            Thread.sleep(100);
        }
        awaitIdle();
    }

    /** Der Assistent ist fertig: eine Weile nichts mehr zu tun (auch kein Satz mehr in der Warteschlange). */
    private void awaitIdle() throws InterruptedException {
        long deadline = System.nanoTime() + TURN_TIMEOUT_MS * 1_000_000;
        while (System.nanoTime() < deadline) {
            if (activity == Activity.IDLE && System.nanoTime() - activityChangedNanos >= IDLE_STABLE_MS * 1_000_000) {
                return;
            }
            Thread.sleep(100);
        }
        log.warn("Demo: the assistant did not finish within {} s", TURN_TIMEOUT_MS / 1000);
    }

    private void awaitEnrollmentEnd() throws InterruptedException {
        long deadline = System.nanoTime() + 90_000_000_000L;
        while (!"done".equals(enrollmentStage) && !"aborted".equals(enrollmentStage) && System.nanoTime() < deadline) {
            Thread.sleep(100);
        }
    }

    @Override
    public void close() {
        running = false;
        thread.interrupt();
    }
}
