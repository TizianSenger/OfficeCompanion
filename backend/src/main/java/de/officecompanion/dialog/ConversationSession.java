package de.officecompanion.dialog;

import de.officecompanion.config.OfficeCompanionProperties;
import de.officecompanion.face.Identity;
import de.officecompanion.llm.CancelToken;
import de.officecompanion.llm.ChatMessage;
import de.officecompanion.llm.LlmClient;
import de.officecompanion.llm.PromptBuilder;
import de.officecompanion.llm.SentenceSplitter;
import de.officecompanion.process.ServiceSupervisor;
import de.officecompanion.speech.SttClient;
import de.officecompanion.tts.SpeakableText;
import de.officecompanion.tts.TtsEngine;
import de.officecompanion.ws.protocol.ServerMessage;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Ein Gespräch mit dem Frontend: Sprachkette Äußerung → STT → LLM (gestreamt) → TTS (satzweise).
 *
 * <p>Jede Äußerung ist eine "Runde" (turnId). Eine neue Äußerung oder Unterbrechung bricht die
 * laufende Runde ab. Wurde eine Runde abgebrochen, bevor der Assistent etwas gesagt hat, wird ihr
 * Text der nächsten Äußerung vorangestellt (die Person hat nur kurz Luft geholt).
 *
 * <p>Datenschutz: Audio wird nur an die Spracherkennung weitergereicht und nicht aufbewahrt. Der
 * Gesprächsverlauf liegt nur im Arbeitsspeicher und wird nach {@code idle-timeout} Stille verworfen.
 */
public final class ConversationSession implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(ConversationSession.class);

    private final SttClient stt;
    private final LlmClient llm;
    private final TtsEngine tts;
    private final PromptBuilder prompts;
    private final Predicate<String> serviceReady;
    private final OfficeCompanionProperties.Conversation config;
    private final ScheduledExecutorService scheduler;
    private final ClientSink sink;

    private final ExecutorService turnExecutor = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("turn").factory());
    private final ExecutorService ttsExecutor = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("tts").factory());
    private final AtomicInteger turnCounter = new AtomicInteger();
    private final AtomicInteger latestRequest = new AtomicInteger();
    private final Deque<ChatMessage> history = new ArrayDeque<>();

    private volatile Turn current;
    private String pendingUserText = "";
    private DialogState dialogState = DialogState.IDLE;
    private Activity activity = Activity.IDLE;
    private ScheduledFuture<?> idleTimer;

    private final OfficeCompanionProperties.Face faceConfig;
    private volatile Identity person;
    private volatile long lastGreetingNanos = Long.MIN_VALUE / 2;

    public ConversationSession(SttClient stt, LlmClient llm, TtsEngine tts, PromptBuilder prompts,
                               Predicate<String> serviceReady, OfficeCompanionProperties.Conversation config,
                               OfficeCompanionProperties.Face faceConfig,
                               ScheduledExecutorService scheduler, ClientSink sink) {
        this.faceConfig = faceConfig;
        this.stt = stt;
        this.llm = llm;
        this.tts = tts;
        this.prompts = prompts;
        this.serviceReady = serviceReady;
        this.config = config;
        this.scheduler = scheduler;
        this.sink = sink;
    }

    // ---- Eingänge vom Frontend --------------------------------------------------------------

    public void onUtterance(byte[] pcm16k) {
        cancelCurrent();
        stopIdleTimer();
        int request = latestRequest.incrementAndGet();
        turnExecutor.submit(() -> runTurn(request, pcm16k, null));
    }

    public void onUserText(String text) {
        if (text == null || text.isBlank()) {
            return;
        }
        cancelCurrent();
        stopIdleTimer();
        int request = latestRequest.incrementAndGet();
        turnExecutor.submit(() -> runTurn(request, null, text.strip()));
    }

    public void onSpeechStart() {
        cancelCurrent();
        stopIdleTimer();
        setStatus(dialogState, Activity.LISTENING);
    }

    public void onPlaybackDone(int turnId) {
        Turn turn = current;
        if (turn != null && turn.id == turnId && turn.ttsFinished) {
            finishTurn(turn);
        }
    }

    public void onCancel() {
        cancelCurrent();
        setStatus(dialogState, Activity.IDLE);
        startIdleTimer();
    }

    public void onReset() {
        cancelCurrent();
        synchronized (history) {
            history.clear();
            pendingUserText = "";
        }
        setStatus(DialogState.IDLE, Activity.IDLE);
    }

    // ---- Eingänge von der Kamera ------------------------------------------------------------

    /** Jemand steht (seit ein paar Bildern) vor dem Terminal. */
    public void onPersonArrived(Identity identity) {
        person = identity;
        boolean greet = identity.known() || faceConfig.greetGuests();
        long now = System.nanoTime();
        synchronized (this) {
            if (!greet || dialogState != DialogState.IDLE || activity != Activity.IDLE
                    || now - lastGreetingNanos < faceConfig.greetCooldown().toNanos()) {
                return;
            }
            lastGreetingNanos = now;
        }
        String text = identity.known() ? "Hallo " + identity.name() + "!" : faceConfig.guestGreeting();
        turnExecutor.submit(() -> runGreeting(text));
    }

    public void onPersonChanged(Identity identity) {
        person = identity;
    }

    /** Die Person ist aus dem Bild gegangen: Gespräch beenden (laufende Antwort abbrechen). */
    public void onPersonLeft() {
        person = null;
        cancelCurrent();
        stopIdleTimer();
        endConversation(true);
    }

    /** Kamera aus: Wer da ist, ist unbekannt – das Gespräch läuft aber weiter. */
    public void onCameraOff() {
        person = null;
    }

    public synchronized ServerMessage.Status status() {
        return new ServerMessage.Status(dialogState, activity);
    }

    // ---- Eine Runde --------------------------------------------------------------------------

    private void runTurn(int request, byte[] pcm, String typedText) {
        Turn turn = new Turn(turnCounter.incrementAndGet());
        current = turn;
        try {
            setStatus(DialogState.CONVERSATION, Activity.THINKING);
            String text = typedText;
            if (pcm != null) {
                if (!serviceReady.test(ServiceSupervisor.STT)) {
                    fail(turn, "Die Spracherkennung ist noch nicht bereit.");
                    return;
                }
                text = stt.transcribe(pcm);
                turn.sttMs = turn.elapsedMs();
                if (turn.cancel.isCancelled()) {
                    return;
                }
                if (text.isBlank()) {
                    turn.finished = true;
                    setStatus(dialogState, Activity.IDLE);
                    startIdleTimer();
                    return;
                }
            }
            synchronized (history) {
                if (!pendingUserText.isEmpty()) {
                    text = pendingUserText + " " + text;
                    pendingUserText = "";
                }
                if (request != latestRequest.get()) {
                    // Inzwischen kam schon die nächste Äußerung: nicht antworten, Text dort voranstellen.
                    pendingUserText = text;
                    turn.finished = true;
                    return;
                }
            }
            turn.userText = text;
            sink.send(new ServerMessage.Transcript(turn.id, text));

            if (!serviceReady.test(ServiceSupervisor.LLM)) {
                fail(turn, "Das Sprachmodell ist noch nicht bereit.");
                return;
            }
            List<ChatMessage> messages;
            synchronized (history) {
                messages = prompts.build(new ArrayList<>(history), text, person);
            }
            var splitter = new SentenceSplitter();
            String answer = llm.streamChat(messages, delta -> {
                if (turn.llmFirstTokenMs == null) {
                    turn.llmFirstTokenMs = turn.elapsedMs();
                }
                sink.send(new ServerMessage.AssistantText(turn.id, delta, false));
                splitter.add(delta).forEach(sentence -> speak(turn, sentence));
            }, turn.cancel);

            if (turn.cancel.isCancelled()) {
                rememberCancelled(turn, answer);
                return;
            }
            splitter.flush().forEach(sentence -> speak(turn, sentence));
            answer = answer.strip();
            sink.send(new ServerMessage.AssistantText(turn.id, answer, true));
            addToHistory(text, answer);
            ttsExecutor.submit(() -> endOfSpeech(turn));
        } catch (Exception e) {
            if (!turn.cancel.isCancelled()) {
                log.warn("Runde {} fehlgeschlagen: {}", turn.id, e.getMessage());
                fail(turn, "Da ist etwas schiefgegangen: " + e.getMessage());
            }
        }
    }

    /** Begrüßung ohne LLM: fester Text, direkt vorgelesen. */
    private void runGreeting(String text) {
        Turn turn = new Turn(turnCounter.incrementAndGet());
        turn.greeting = true;
        current = turn;
        setStatus(DialogState.GREETING, Activity.SPEAKING);
        sink.send(new ServerMessage.AssistantText(turn.id, text, true));
        synchronized (history) {
            history.addLast(ChatMessage.assistant(text));
        }
        speak(turn, text);
        ttsExecutor.submit(() -> endOfSpeech(turn));
    }

    /** Synthetisiert einen Satz (der Reihe nach, parallel zur weiteren LLM-Ausgabe) und schickt ihn. */
    private void speak(Turn turn, String sentence) {
        ttsExecutor.submit(() -> {
            if (turn.cancel.isCancelled() || !serviceReady.test(ServiceSupervisor.TTS)) {
                return;
            }
            String speakable = SpeakableText.of(sentence);
            if (speakable.isEmpty()) {
                return;
            }
            try {
                byte[] wav = tts.synthesizeWav(speakable);
                if (turn.cancel.isCancelled()) {
                    return;
                }
                if (turn.firstAudioMs == null) {
                    turn.firstAudioMs = turn.elapsedMs();
                    setStatus(DialogState.CONVERSATION, Activity.SPEAKING);
                }
                turn.audioSent = true;
                sink.sendAudio(turn.id, wav);
            } catch (Exception e) {
                log.warn("Sprachausgabe fehlgeschlagen: {}", e.getMessage());
            }
        });
    }

    /** Läuft nach dem letzten Satz im TTS-Thread. */
    private void endOfSpeech(Turn turn) {
        if (turn.cancel.isCancelled()) {
            return;
        }
        turn.ttsFinished = true;
        sink.send(new ServerMessage.TtsEnd(turn.id));
        if (!turn.greeting) {
            sink.send(new ServerMessage.Metrics(turn.id, turn.sttMs, turn.llmFirstTokenMs, turn.firstAudioMs, turn.elapsedMs()));
            log.info("Runde {}: STT {} ms, LLM erstes Token {} ms, erstes Audio {} ms, gesamt {} ms",
                    turn.id, turn.sttMs, turn.llmFirstTokenMs, turn.firstAudioMs, turn.elapsedMs());
        }
        if (!turn.audioSent) {
            finishTurn(turn); // nichts abzuspielen: Frontend meldet kein playback_done
        }
    }

    private void finishTurn(Turn turn) {
        if (turn.finished) {
            return;
        }
        turn.finished = true;
        setStatus(DialogState.CONVERSATION, Activity.IDLE);
        startIdleTimer();
    }

    private void fail(Turn turn, String message) {
        turn.finished = true;
        sink.send(new ServerMessage.Error(message));
        setStatus(dialogState, Activity.IDLE);
        startIdleTimer();
    }

    private void cancelCurrent() {
        Turn turn = current;
        if (turn == null || turn.finished || turn.cancel.isCancelled()) {
            return;
        }
        turn.cancel.cancel();
        sink.send(new ServerMessage.StopAudio(turn.id));
    }

    private void rememberCancelled(Turn turn, String partialAnswer) {
        synchronized (history) {
            if (turn.audioSent && !partialAnswer.isBlank()) {
                // Angefangene Antwort behalten, damit das Modell den Faden nicht verliert.
                addToHistory(turn.userText, partialAnswer.strip() + " …");
            } else if (turn.userText != null) {
                pendingUserText = turn.userText;
            }
        }
    }

    private void addToHistory(String user, String assistant) {
        synchronized (history) {
            history.addLast(ChatMessage.user(user));
            history.addLast(ChatMessage.assistant(assistant));
            while (history.size() > config.maxHistoryTurns() * 2) {
                history.removeFirst();
            }
        }
    }

    // ---- Status und Gesprächsende ------------------------------------------------------------

    private void setStatus(DialogState state, Activity act) {
        synchronized (this) {
            if (state == dialogState && act == activity) {
                return;
            }
            dialogState = state;
            activity = act;
        }
        sink.send(new ServerMessage.Status(state, act));
    }

    private synchronized void startIdleTimer() {
        stopIdleTimer();
        idleTimer = scheduler.schedule(() -> endConversation(false), config.idleTimeout().toMillis(), TimeUnit.MILLISECONDS);
    }

    private synchronized void stopIdleTimer() {
        if (idleTimer != null) {
            idleTimer.cancel(false);
            idleTimer = null;
        }
    }

    /**
     * Nach Stille oder wenn die Person gegangen ist: Gespräch beenden, Verlauf verwerfen.
     * (Ab Schritt 5: vorher zusammenfassen.)
     */
    private void endConversation(boolean force) {
        Turn turn = current;
        if (!force && turn != null && !turn.finished) {
            return;
        }
        synchronized (history) {
            history.clear();
            pendingUserText = "";
        }
        setStatus(DialogState.IDLE, Activity.IDLE);
        log.info(force ? "Gespräch beendet (Person gegangen)" : "Gespräch nach Stille beendet");
    }

    @Override
    public void close() {
        cancelCurrent();
        stopIdleTimer();
        turnExecutor.shutdownNow();
        ttsExecutor.shutdownNow();
        synchronized (history) {
            history.clear();
        }
    }

    private static final class Turn {
        final int id;
        final long startNanos = System.nanoTime();
        final CancelToken cancel = new CancelToken();
        volatile String userText;
        volatile Long sttMs;
        volatile Long llmFirstTokenMs;
        volatile Long firstAudioMs;
        volatile boolean audioSent;
        volatile boolean greeting;
        volatile boolean ttsFinished;
        volatile boolean finished;

        Turn(int id) {
            this.id = id;
        }

        long elapsedMs() {
            return (System.nanoTime() - startNanos) / 1_000_000;
        }
    }
}
