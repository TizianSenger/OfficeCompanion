package de.officecompanion.dialog;

import de.officecompanion.config.OfficeCompanionProperties;
import de.officecompanion.db.PersonRepository;
import de.officecompanion.face.Identity;
import de.officecompanion.llm.CancelToken;
import de.officecompanion.llm.ChatMessage;
import de.officecompanion.llm.LlmClient;
import de.officecompanion.llm.PromptBuilder;
import de.officecompanion.llm.SentenceSplitter;
import de.officecompanion.llm.ToolCall;
import de.officecompanion.llm.ToolSpec;
import de.officecompanion.memory.MemoryService;
import de.officecompanion.process.ServiceSupervisor;
import de.officecompanion.speech.SttClient;
import de.officecompanion.tts.SpeakableText;
import de.officecompanion.tts.TtsEngine;
import de.officecompanion.ws.protocol.ServerMessage;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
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
 * Ein Gespräch mit dem Frontend – die Dialog-Zustandsmaschine (IDLE, GREETING, CONVERSATION,
 * ENROLLMENT, FORGET) mit der Sprachkette Äußerung → STT → LLM (gestreamt, mit Werkzeugen) → TTS.
 *
 * <p>Jede Äußerung ist eine "Runde" (turnId). Eine neue Äußerung oder Unterbrechung bricht die laufende
 * Runde ab; wurde sie abgebrochen, bevor der Assistent etwas gesagt hat, wird ihr Text der nächsten
 * Äußerung vorangestellt.
 *
 * <p>Feste Befehle ("Lern mich kennen", "Was weißt du über mich?", "Vergiss mich") werden ohne LLM
 * behandelt, damit Einwilligung und Löschen verlässlich funktionieren.
 *
 * <p>Datenschutz: Audio wird nur an die Spracherkennung weitergereicht. Der Verlauf liegt im Speicher und
 * wird am Gesprächsende verworfen; nur für eingewilligte Personen wird eine Zusammenfassung gespeichert.
 */
public final class ConversationSession implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(ConversationSession.class);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d. MMMM yyyy", Locale.GERMAN)
            .withZone(ZoneId.systemDefault());
    private static final int MAX_TOOL_ROUNDS = 3;

    static final List<ToolSpec> MEMORY_TOOLS = List.of(
            ToolSpec.withString("merke_dir", "Speichert einen Fakt über die Person, mit der du sprichst, dauerhaft.",
                    "fakt", "Der Fakt in einem kurzen Satz, z. B. 'Anna trinkt ihren Kaffee schwarz.'"),
            ToolSpec.withString("suche_erinnerung", "Sucht in den gespeicherten Erinnerungen an die Person.",
                    "anfrage", "Wonach gesucht werden soll"));

    private final SttClient stt;
    private final LlmClient llm;
    private final TtsEngine tts;
    private final PromptBuilder prompts;
    private final Predicate<String> serviceReady;
    private final PersonalData personal;
    private final OfficeCompanionProperties.Conversation config;
    private final OfficeCompanionProperties.Face faceConfig;
    private final OfficeCompanionProperties.Memory memoryConfig;
    private final ScheduledExecutorService scheduler;
    private final ClientSink sink;

    private final ExecutorService turnExecutor = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("turn").factory());
    private final ExecutorService ttsExecutor = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("tts").factory());
    private final AtomicInteger turnCounter = new AtomicInteger();
    private final AtomicInteger latestRequest = new AtomicInteger();
    private final Deque<ChatMessage> history = new ArrayDeque<>();

    private volatile FaceCapture capture = FaceCapture.NONE;
    private volatile Turn current;
    private volatile Identity person;
    private volatile String personRole;
    private volatile long lastGreetingNanos = Long.MIN_VALUE / 2;
    private volatile EnrollmentFlow enrollment;
    private volatile boolean awaitingForgetConfirmation;
    private String pendingUserText = "";
    private DialogState dialogState = DialogState.IDLE;
    private Activity activity = Activity.IDLE;
    private ScheduledFuture<?> idleTimer;

    // Gespräch einer eingewilligten Person (für die Zusammenfassung am Ende)
    private Long convPersonId;
    private Instant convStart;
    private int convTurns;

    public ConversationSession(SttClient stt, LlmClient llm, TtsEngine tts, PromptBuilder prompts,
                               Predicate<String> serviceReady, PersonalData personal,
                               OfficeCompanionProperties.Conversation config,
                               OfficeCompanionProperties.Face faceConfig,
                               OfficeCompanionProperties.Memory memoryConfig,
                               ScheduledExecutorService scheduler, ClientSink sink) {
        this.stt = stt;
        this.llm = llm;
        this.tts = tts;
        this.prompts = prompts;
        this.serviceReady = serviceReady;
        this.personal = personal;
        this.config = config;
        this.faceConfig = faceConfig;
        this.memoryConfig = memoryConfig;
        this.scheduler = scheduler;
        this.sink = sink;
    }

    public void setFaceCapture(FaceCapture capture) {
        this.capture = capture == null ? FaceCapture.NONE : capture;
    }

    // ---- Eingänge vom Frontend --------------------------------------------------------------

    public void onUtterance(byte[] pcm16k) {
        cancelCurrent();
        stopIdleTimer();
        int request = latestRequest.incrementAndGet();
        submit(() -> runTurn(request, pcm16k, null));
    }

    public void onUserText(String text) {
        if (text == null || text.isBlank()) {
            return;
        }
        cancelCurrent();
        stopIdleTimer();
        int request = latestRequest.incrementAndGet();
        submit(() -> runTurn(request, null, text.strip()));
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
        EnrollmentFlow flow = enrollment;
        if (flow != null) {
            flow.abort("Abgebrochen. Ich habe nichts gespeichert.");
        }
        awaitingForgetConfirmation = false;
        endConversation(true);
    }

    public void onEnrollmentStart() {
        submit(this::startEnrollment);
    }

    public void onEnrollmentConsent(boolean yes) {
        EnrollmentFlow flow = enrollment;
        if (flow != null) {
            submit(() -> flow.onConsentButton(yes));
        }
    }

    public void onEnrollmentCancel() {
        EnrollmentFlow flow = enrollment;
        if (flow != null) {
            submit(() -> flow.abort("Abgebrochen. Ich habe nichts gespeichert."));
        }
    }

    public void onMyDataRequest() {
        submit(() -> {
            Identity p = person;
            if (p != null && p.known()) {
                sendMyData(p.personId());
            }
        });
    }

    public void onDeleteMyMemory(long memoryId) {
        submit(() -> {
            Identity p = person;
            if (p != null && p.known() && personal.deleteMemory(p.personId(), memoryId)) {
                sendMyData(p.personId());
            }
        });
    }

    public void onForgetMe() {
        submit(this::askForget);
    }

    /** Aufgabe in die Reihe der Runden stellen (nach dem Schließen der Sitzung still ignoriert). */
    private void submit(Runnable task) {
        try {
            turnExecutor.submit(task);
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            // Sitzung bereits geschlossen
        }
    }

    public synchronized ServerMessage.Status status() {
        return new ServerMessage.Status(dialogState, activity);
    }

    // ---- Eingänge von der Kamera ------------------------------------------------------------

    /** Jemand steht (seit ein paar Bildern) vor dem Terminal. */
    public void onPersonArrived(Identity identity) {
        setPerson(identity);
        boolean greet = identity.known() || faceConfig.greetGuests();
        long now = System.nanoTime();
        synchronized (this) {
            if (!greet || dialogState != DialogState.IDLE || activity != Activity.IDLE
                    || now - lastGreetingNanos < faceConfig.greetCooldown().toNanos()) {
                return;
            }
            lastGreetingNanos = now;
        }
        String text = identity.known() ? "Hallo " + identity.name() + "! Schön, dich zu sehen." : faceConfig.guestGreeting();
        say(text, DialogState.GREETING, true);
    }

    /** Die erkannte Person hat sich geändert (z. B. nach dem Kennenlernen, oder jemand anderes steht da). */
    public void onPersonChanged(Identity identity) {
        Identity prev = person;
        boolean otherKnownPerson = prev != null && prev.known()
                && (identity == null || !identity.known() || !Objects.equals(prev.personId(), identity.personId()));
        if (otherKnownPerson) {
            // Jemand anderes steht jetzt da: Gespräch der vorherigen Person abschließen
            cancelCurrent();
            endConversation(true);
            if (identity != null) {
                onPersonArrived(identity);
                return;
            }
        }
        setPerson(identity);
    }

    /** Die Person ist aus dem Bild gegangen: Gespräch beenden (laufende Antwort abbrechen). */
    public void onPersonLeft() {
        EnrollmentFlow flow = enrollment;
        if (flow != null) {
            flow.abort("Ich habe nichts gespeichert.");
        }
        awaitingForgetConfirmation = false;
        setPerson(null);
        cancelCurrent();
        stopIdleTimer();
        endConversation(true);
    }

    /** Kamera aus: Wer da ist, ist unbekannt – das Gespräch läuft aber weiter. */
    public void onCameraOff() {
        setPerson(null);
    }

    private void setPerson(Identity identity) {
        person = identity;
        personRole = null;
        if (identity != null && identity.known()) {
            try {
                personRole = personal.person(identity.personId()).map(PersonRepository.Person::role).orElse(null);
            } catch (RuntimeException e) {
                log.warn("Profil konnte nicht geladen werden: {}", e.getMessage());
            }
        }
    }

    // ---- Eine Runde --------------------------------------------------------------------------

    private void runTurn(int request, byte[] pcm, String typedText) {
        Turn turn = new Turn(turnCounter.incrementAndGet());
        current = turn;
        try {
            setStatus(dialogState == DialogState.IDLE ? DialogState.CONVERSATION : dialogState, Activity.THINKING);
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

            if (handleFixedCommands(turn, text)) {
                return;
            }
            answerWithLlm(turn, text);
        } catch (Exception e) {
            if (!turn.cancel.isCancelled()) {
                log.warn("Runde {} fehlgeschlagen: {}", turn.id, e.getMessage());
                fail(turn, "Da ist etwas schiefgegangen: " + e.getMessage());
            }
        }
    }

    /** Kennenlernen, Löschen-Bestätigung und feste Befehle. @return true, wenn erledigt */
    private boolean handleFixedCommands(Turn turn, String text) {
        EnrollmentFlow flow = enrollment;
        if (flow != null && flow.active()) {
            turn.finished = true;
            setStatus(dialogState, Activity.IDLE); // falls der Ablauf nichts sagt (z. B. während der Aufnahme)
            flow.onText(text);
            return true;
        }
        if (awaitingForgetConfirmation) {
            awaitingForgetConfirmation = false;
            turn.finished = true;
            confirmForget(Intents.isClearYes(text));
            return true;
        }
        switch (Intents.classify(text)) {
            case ENROLL -> {
                turn.finished = true;
                startEnrollment();
                return true;
            }
            case WHAT_DO_YOU_KNOW -> {
                turn.finished = true;
                tellWhatIKnow();
                return true;
            }
            case FORGET_ME -> {
                turn.finished = true;
                askForget();
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    private void answerWithLlm(Turn turn, String text) throws Exception {
        if (!serviceReady.test(ServiceSupervisor.LLM)) {
            fail(turn, "Das Sprachmodell ist noch nicht bereit.");
            return;
        }
        Identity p = person;
        boolean known = p != null && p.known();
        List<String> memories = known ? safeRelevantMemories(p.personId(), text) : List.of();
        List<ChatMessage> messages;
        synchronized (history) {
            messages = new ArrayList<>(prompts.build(new ArrayList<>(history), text, p, personRole, memories));
        }
        var splitter = new SentenceSplitter();
        var answer = new StringBuilder();
        for (int round = 0; round < MAX_TOOL_ROUNDS; round++) {
            LlmClient.Result result = llm.chat(messages, known ? MEMORY_TOOLS : List.of(), delta -> {
                if (turn.llmFirstTokenMs == null) {
                    turn.llmFirstTokenMs = turn.elapsedMs();
                }
                sink.send(new ServerMessage.AssistantText(turn.id, delta, false));
                splitter.add(delta).forEach(sentence -> speak(turn, sentence));
            }, turn.cancel);
            if (turn.cancel.isCancelled()) {
                rememberCancelled(turn, answer.append(result.text()).toString());
                return;
            }
            answer.append(result.text());
            if (!result.hasToolCalls() || !known) {
                break;
            }
            messages.add(ChatMessage.assistantToolCalls(result.text(), result.toolCalls()));
            for (ToolCall call : result.toolCalls()) {
                messages.add(ChatMessage.toolResult(call, runTool(p.personId(), call)));
            }
        }
        splitter.flush().forEach(sentence -> speak(turn, sentence));
        String full = answer.toString().strip();
        sink.send(new ServerMessage.AssistantText(turn.id, full, true));
        addToHistory(text, full);
        if (known) {
            countConversationTurn(p.personId());
        }
        ttsExecutor.submit(() -> endOfSpeech(turn));
    }

    private List<String> safeRelevantMemories(long personId, String text) {
        try {
            return personal.relevantMemories(personId, text);
        } catch (RuntimeException e) {
            log.warn("Erinnerungen konnten nicht geladen werden: {}", e.getMessage());
            return List.of();
        }
    }

    private String runTool(long personId, ToolCall call) {
        try {
            return switch (call.name()) {
                case "merke_dir" -> {
                    String fact = call.argument("fakt").strip();
                    if (fact.isEmpty()) {
                        yield "Kein Fakt angegeben.";
                    }
                    personal.remember(personId, MemoryService.FACT, fact);
                    sink.send(new ServerMessage.Notice("Gemerkt: " + fact));
                    yield "Gespeichert.";
                }
                case "suche_erinnerung" -> {
                    List<String> hits = personal.searchMemories(personId, call.argument("anfrage"));
                    yield hits.isEmpty() ? "Dazu ist nichts gespeichert." : "Gespeicherte Erinnerungen:\n- " + String.join("\n- ", hits);
                }
                default -> "Unbekanntes Werkzeug: " + call.name();
            };
        } catch (RuntimeException e) {
            log.warn("Werkzeug {} fehlgeschlagen: {}", call.name(), e.getMessage());
            return "Fehler: " + e.getMessage();
        }
    }

    // ---- Kennenlernen -------------------------------------------------------------------------

    private void startEnrollment() {
        EnrollmentFlow running = enrollment;
        if (running != null && running.active()) {
            return;
        }
        Identity p = person;
        if (p != null && p.known()) {
            say("Ich kenne dich doch schon, " + p.name() + ".", DialogState.CONVERSATION, false);
            return;
        }
        if (p == null || !capture.singleFaceVisible()) {
            say("Dafür muss ich dich sehen. Stell dich bitte allein vor die Kamera und sag dann noch einmal: "
                    + "Lern mich kennen.", DialogState.CONVERSATION, false);
            return;
        }
        stopIdleTimer();
        var flow = new EnrollmentFlow(new EnrollmentFlow.Host() {
            @Override
            public void say(String text) {
                ConversationSession.this.say(text, DialogState.ENROLLMENT, false);
            }

            @Override
            public void send(ServerMessage message) {
                sink.send(message);
            }

            @Override
            public long save(String name, String role, PersonRepository.Consent consent, List<float[]> vectors) {
                return personal.enroll(name, role, consent, vectors);
            }

            @Override
            public void finished(Identity identity) {
                enrollment = null;
                if (identity != null) {
                    setPerson(identity);
                    capture.refreshIdentities();
                }
                setStatus(DialogState.CONVERSATION, activity);
            }
        }, capture, scheduler);
        enrollment = flow;
        setStatus(DialogState.ENROLLMENT, activity);
        flow.start();
    }

    // ---- Auskunft und Löschen -------------------------------------------------------------------

    private void tellWhatIKnow() {
        Identity p = person;
        if (p == null || !p.known()) {
            say("Über dich habe ich nichts gespeichert – für mich bist du ein Gast. Wenn du möchtest, dass ich dich "
                    + "wiedererkenne, sag: Lern mich kennen.", DialogState.CONVERSATION, false);
            return;
        }
        PersonalData.Overview o = personal.overview(p.personId());
        var sb = new StringBuilder("Das habe ich über dich gespeichert: Dein Name ist ").append(o.person().name());
        if (o.person().role() != null && !o.person().role().isBlank()) {
            sb.append(", deine Rolle: ").append(o.person().role());
        }
        sb.append(". ");
        if (o.consent() != null) {
            sb.append("Deine Einwilligung hast du am ").append(DATE.format(Instant.parse(o.consent().timestamp())))
                    .append(" gegeben. ");
        }
        sb.append("Dazu ").append(o.faceVectors()).append(" Gesichtsmerkmale als Zahlenvektoren, keine Fotos. ");
        List<PersonRepository.Memory> facts = o.memories().stream()
                .filter(m -> !MemoryService.SUMMARY.equals(m.type())).toList();
        long summaries = o.memories().size() - facts.size();
        if (facts.isEmpty() && summaries == 0) {
            sb.append("Erinnerungen habe ich noch keine. ");
        } else {
            if (!facts.isEmpty()) {
                sb.append("Ich habe mir gemerkt: ");
                facts.stream().limit(5).forEach(m -> sb.append(m.text().replaceAll("[.!]+$", "")).append(". "));
                if (facts.size() > 5) {
                    sb.append("Und ").append(facts.size() - 5).append(" weitere Dinge. ");
                }
            }
            if (summaries > 0) {
                sb.append("Außerdem ").append(summaries).append(summaries == 1 ? " Gesprächszusammenfassung. " : " Gesprächszusammenfassungen. ");
            }
        }
        sb.append("Alles steht auch auf dem Bildschirm, dort kannst du einzelne Einträge löschen.");
        sendMyData(p.personId());
        say(sb.toString(), DialogState.CONVERSATION, false);
    }

    private void askForget() {
        Identity p = person;
        if (p == null || !p.known()) {
            say("Über dich habe ich nichts gespeichert – es gibt nichts zu löschen.", DialogState.CONVERSATION, false);
            return;
        }
        awaitingForgetConfirmation = true;
        say("Soll ich wirklich alles über dich löschen, also Profil, Gesichtsmerkmale, Erinnerungen und Gespräche? "
                + "Sag Ja, um es zu bestätigen.", DialogState.FORGET, false);
    }

    private void confirmForget(boolean yes) {
        Identity p = person;
        if (!yes || p == null || !p.known()) {
            say("Okay, ich lösche nichts.", DialogState.CONVERSATION, false);
            return;
        }
        long id = p.personId();
        synchronized (this) {
            convPersonId = null; // nichts mehr zusammenfassen
        }
        synchronized (history) {
            history.clear();
            pendingUserText = "";
        }
        personal.forget(id);
        setPerson(Identity.GUEST);
        capture.refreshIdentities();
        sink.send(new ServerMessage.Presence(true, Identity.GUEST.label(), false));
        say("Erledigt. Ich habe alles über dich gelöscht. Für mich bist du jetzt ein Gast.", DialogState.CONVERSATION, false);
        log.info("Person auf Wunsch vollständig gelöscht");
    }

    private void sendMyData(long personId) {
        try {
            PersonalData.Overview o = personal.overview(personId);
            sink.send(new ServerMessage.MyData(personId, o.person().name(), o.person().role(), o.person().createdAt(),
                    o.consent() == null ? null : o.consent().timestamp(),
                    o.consent() == null ? null : o.consent().noticeVersion(), o.faceVectors(),
                    o.memories().stream().map(m -> new ServerMessage.MemoryItem(m.id(), m.type(), m.text(), m.createdAt())).toList(),
                    o.conversations()));
        } catch (RuntimeException e) {
            log.warn("Daten der Person konnten nicht geladen werden: {}", e.getMessage());
        }
    }

    // ---- Feste Texte (Begrüßung, Kennenlernen, Auskunft) ----------------------------------------

    /** Sagt einen festen Text ohne LLM – als eigene Runde, der Reihe nach. */
    private void say(String text, DialogState state, boolean intoHistory) {
        submit(() -> {
            Turn turn = new Turn(turnCounter.incrementAndGet());
            turn.fixed = true;
            current = turn;
            setStatus(state, Activity.SPEAKING);
            sink.send(new ServerMessage.AssistantText(turn.id, text, true));
            if (intoHistory) {
                synchronized (history) {
                    history.addLast(ChatMessage.assistant(text));
                }
            }
            SentenceSplitter splitter = new SentenceSplitter();
            splitter.add(text).forEach(s -> speak(turn, s));
            splitter.flush().forEach(s -> speak(turn, s));
            ttsExecutor.submit(() -> endOfSpeech(turn));
        });
    }

    // ---- Sprachausgabe ---------------------------------------------------------------------------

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
                    setStatus(dialogState, Activity.SPEAKING);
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
        if (!turn.fixed) {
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
        DialogState next = switch (dialogState) {
            case ENROLLMENT, FORGET -> dialogState;
            default -> DialogState.CONVERSATION;
        };
        EnrollmentFlow flow = enrollment;
        if (next == DialogState.ENROLLMENT && (flow == null || !flow.active())) {
            next = DialogState.CONVERSATION;
        }
        if (next == DialogState.FORGET && !awaitingForgetConfirmation) {
            next = DialogState.CONVERSATION;
        }
        setStatus(next, Activity.IDLE);
        if (enrollment == null) {
            startIdleTimer();
        }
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

    private synchronized void countConversationTurn(long personId) {
        if (convPersonId == null || convPersonId != personId) {
            convPersonId = personId;
            convStart = Instant.now();
            convTurns = 0;
        }
        convTurns++;
    }

    /**
     * Nach Stille oder wenn die Person gegangen ist: Gespräch beenden, Verlauf verwerfen. Für eine
     * eingewilligte Person wird das Gespräch vorher zusammengefasst und gespeichert.
     */
    private void endConversation(boolean force) {
        Turn turn = current;
        if (!force && (turn != null && !turn.finished || enrollment != null)) {
            return;
        }
        List<ChatMessage> transcript;
        synchronized (history) {
            transcript = new ArrayList<>(history);
            history.clear();
            pendingUserText = "";
        }
        Long pid;
        Instant start;
        int turns;
        synchronized (this) {
            pid = convPersonId;
            start = convStart;
            turns = convTurns;
            convPersonId = null;
            convTurns = 0;
        }
        if (pid != null && turns > 0) {
            Thread.ofVirtual().name("summary").start(() -> summarize(pid, start, transcript));
        }
        setStatus(DialogState.IDLE, Activity.IDLE);
        log.info(force ? "Gespräch beendet" : "Gespräch nach Stille beendet");
    }

    private void summarize(long personId, Instant start, List<ChatMessage> transcript) {
        String summary = null;
        if (memoryConfig.summarize()) {
            try {
                String name = personal.person(personId).map(PersonRepository.Person::name).orElse("die Person");
                var sb = new StringBuilder();
                for (ChatMessage m : transcript) {
                    if ("user".equals(m.role())) {
                        sb.append(name).append(": ").append(m.content()).append('\n');
                    } else if ("assistant".equals(m.role())) {
                        sb.append("Assistent: ").append(m.content()).append('\n');
                    }
                }
                String result = llm.streamChat(List.of(
                        ChatMessage.system("Fasse das folgende Gespräch in höchstens drei kurzen Sätzen auf Deutsch zusammen. "
                                + "Halte nur fest, was für künftige Gespräche mit " + name + " nützlich ist: Wünsche, "
                                + "Vereinbarungen, Fakten über die Person. Schreibe in der dritten Person. Wenn nichts davon "
                                + "vorkommt, antworte nur mit dem Wort NICHTS."),
                        ChatMessage.user(sb.toString())), d -> { }, new CancelToken()).strip();
                if (!result.isBlank() && !result.toUpperCase(Locale.GERMAN).startsWith("NICHTS")) {
                    summary = result;
                }
            } catch (Exception e) {
                log.warn("Zusammenfassung fehlgeschlagen: {}", e.getMessage());
            }
        }
        try {
            personal.saveConversation(personId, start, Instant.now(), summary);
        } catch (RuntimeException e) {
            log.warn("Gespräch konnte nicht gespeichert werden: {}", e.getMessage());
        }
    }

    @Override
    public void close() {
        EnrollmentFlow flow = enrollment;
        if (flow != null) {
            capture.stopCapture();
        }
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
        volatile boolean ttsFinished;
        volatile boolean finished;
        volatile boolean fixed;

        Turn(int id) {
            this.id = id;
        }

        long elapsedMs() {
            return (System.nanoTime() - startNanos) / 1_000_000;
        }
    }
}
