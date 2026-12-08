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
import de.officecompanion.stage.StageCard;
import de.officecompanion.stage.StageTool;
import de.officecompanion.tts.SpeakableText;
import de.officecompanion.tts.TtsEngine;
import de.officecompanion.weather.WeatherService;
import de.officecompanion.ws.protocol.ServerMessage;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
 * <p>Feste Befehle ("Get to know me", "What do you know about me?", "Forget me") werden ohne LLM
 * behandelt, damit Einwilligung und Löschen verlässlich funktionieren.
 *
 * <p>Datenschutz: Audio wird nur an die Spracherkennung weitergereicht. Der Verlauf liegt im Speicher und
 * wird am Gesprächsende verworfen; nur für eingewilligte Personen wird eine Zusammenfassung gespeichert.
 */
public final class ConversationSession implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(ConversationSession.class);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.ENGLISH)
            .withZone(ZoneId.systemDefault());
    private static final int MAX_TOOL_ROUNDS = 3;
    static final String WEATHER_HINT = "\nYou have no weather information of your own. For every question about the weather, "
            + "temperature, rain, snow, wind or what to wear outside, first call the tool get_weather and answer only "
            + "from its result. Never guess the weather.";

    static final List<ToolSpec> MEMORY_TOOLS = List.of(
            ToolSpec.withString("merke_dir", "Permanently stores a fact about the person you are talking to.",
                    "fakt", "The fact in one short sentence, e.g. 'Anna takes her coffee black.'"),
            ToolSpec.withString("suche_erinnerung", "Searches the stored memories about the person.",
                    "anfrage", "What to search for"));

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
    private volatile WeatherService weather;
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

    /** Wetter-Werkzeug; null = keins. */
    public void setWeather(WeatherService weather) {
        this.weather = weather;
    }

    /** Werkzeuge für diese Runde: Wetter für alle, Gedächtnis nur für bekannte Personen (Einwilligung). */
    private List<ToolSpec> toolsFor(boolean known) {
        var tools = new ArrayList<ToolSpec>();
        tools.add(StageTool.spec());
        WeatherService w = weather;
        if (w != null && w.enabled()) {
            tools.add(weatherTool(w.defaultLocation()));
        }
        if (known) {
            tools.addAll(MEMORY_TOOLS);
        }
        return tools;
    }

    static ToolSpec weatherTool(String defaultLocation) {
        String where = defaultLocation == null || defaultLocation.isBlank()
                ? "No default location is set, so ask for a place if none was named."
                : "Leave location empty for the office location (" + defaultLocation + ").";
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("location", Map.of("type", "string", "description", "City, optionally with country, e.g. 'Paris, France'. " + where));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", props);
        schema.put("required", List.of());
        return new ToolSpec("get_weather", "Current weather and the forecast for today and the next two days. "
                + "Use it whenever someone asks about the weather, temperature, rain, snow or what to wear.", schema);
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
            flow.abort("Cancelled. I haven't stored anything.");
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
            submit(() -> flow.abort("Cancelled. I haven't stored anything."));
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
        String text = identity.known() ? "Hello " + identity.name() + "! Good to see you." : faceConfig.guestGreeting();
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
            flow.abort("I haven't stored anything.");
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
                log.warn("Could not load profile: {}", e.getMessage());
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
                    fail(turn, "Speech recognition is not ready yet.");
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
                log.warn("Turn {} failed: {}", turn.id, e.getMessage());
                fail(turn, "Something went wrong: " + e.getMessage());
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
            fail(turn, "The language model is not ready yet.");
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
        List<ToolSpec> tools = toolsFor(known);
        messages.set(0, ChatMessage.system(messages.get(0).content() + StageTool.HINT));
        if (tools.stream().anyMatch(t -> t.name().equals("get_weather"))) {
            // Kleine Modelle raten sonst das Wetter, statt das Werkzeug zu benutzen.
            messages.set(0, ChatMessage.system(messages.get(0).content() + WEATHER_HINT));
        }
        for (int round = 0; round < MAX_TOOL_ROUNDS; round++) {
            LlmClient.Result result = llm.chat(messages, tools, delta -> {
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
            if (!result.hasToolCalls() || tools.isEmpty()) {
                break;
            }
            messages.add(ChatMessage.assistantToolCalls(result.text(), result.toolCalls()));
            for (ToolCall call : result.toolCalls()) {
                messages.add(ChatMessage.toolResult(call, runTool(known ? p.personId() : null, call, turn.id)));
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
            log.warn("Could not load memories: {}", e.getMessage());
            return List.of();
        }
    }

    private String runTool(Long personId, ToolCall call, int turnId) {
        try {
            if (personId == null && MEMORY_TOOLS.stream().anyMatch(t -> t.name().equals(call.name()))) {
                return "Not available: this person is not known (no consent to store anything).";
            }
            return switch (call.name()) {
                case "get_weather" -> weatherReport(call.argument("location"), turnId);
                case StageTool.NAME -> {
                    try {
                        showOnStage(turnId, StageTool.parse(call.arguments() == null ? Map.of() : call.arguments()));
                        yield "Shown on the screen.";
                    } catch (IllegalArgumentException e) {
                        yield "Not shown: " + e.getMessage();
                    }
                }
                case "merke_dir" -> {
                    String fact = call.argument("fakt").strip();
                    if (fact.isEmpty()) {
                        yield "No fact given.";
                    }
                    personal.remember(personId, MemoryService.FACT, fact);
                    sink.send(new ServerMessage.Notice("Remembered: " + fact));
                    yield "Saved.";
                }
                case "suche_erinnerung" -> {
                    List<String> hits = personal.searchMemories(personId, call.argument("anfrage"));
                    yield hits.isEmpty() ? "Nothing stored about that." : "Stored memories:\n- " + String.join("\n- ", hits);
                }
                default -> "Unknown tool: " + call.name();
            };
        } catch (RuntimeException e) {
            log.warn("Tool {} failed: {}", call.name(), e.getMessage());
            return "Error: " + e.getMessage();
        }
    }

    private String weatherReport(String location, int turnId) {
        WeatherService w = weather;
        if (w == null || !w.enabled()) {
            return "The weather tool is switched off.";
        }
        try {
            WeatherService.Report report = w.report(location);
            if (report.card() != null) {
                showOnStage(turnId, report.card()); // automatisch: Wetterkarte auf die Bühne
            }
            return report.text();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "Cancelled.";
        } catch (Exception e) {
            log.info("Weather lookup failed: {}", e.getMessage());
            return "Weather not available right now: " + e.getMessage();
        }
    }

    private void showOnStage(int turnId, StageCard card) {
        sink.send(new ServerMessage.Stage(turnId, java.util.UUID.randomUUID().toString(), card));
    }

    // ---- Kennenlernen -------------------------------------------------------------------------

    private void startEnrollment() {
        EnrollmentFlow running = enrollment;
        if (running != null && running.active()) {
            return;
        }
        Identity p = person;
        if (p != null && p.known()) {
            say("I already know you, " + p.name() + ".", DialogState.CONVERSATION, false);
            return;
        }
        if (p == null || !capture.singleFaceVisible()) {
            say("For that I need to see you. Please stand alone in front of the camera and then say again: "
                    + "Get to know me.", DialogState.CONVERSATION, false);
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
            say("I haven't stored anything about you – to me you are a guest. If you'd like me to recognize you, "
                    + "just say: Get to know me.", DialogState.CONVERSATION, false);
            return;
        }
        PersonalData.Overview o = personal.overview(p.personId());
        var sb = new StringBuilder("This is what I have stored about you: your name is ").append(o.person().name());
        if (o.person().role() != null && !o.person().role().isBlank()) {
            sb.append(", your role: ").append(o.person().role());
        }
        sb.append(". ");
        if (o.consent() != null) {
            sb.append("You gave your consent on ").append(DATE.format(Instant.parse(o.consent().timestamp())))
                    .append(". ");
        }
        sb.append("Plus ").append(o.faceVectors()).append(" face feature vectors – numbers, no photos. ");
        List<PersonRepository.Memory> facts = o.memories().stream()
                .filter(m -> !MemoryService.SUMMARY.equals(m.type())).toList();
        long summaries = o.memories().size() - facts.size();
        if (facts.isEmpty() && summaries == 0) {
            sb.append("I don't have any memories yet. ");
        } else {
            if (!facts.isEmpty()) {
                sb.append("I have remembered: ");
                facts.stream().limit(5).forEach(m -> sb.append(m.text().replaceAll("[.!]+$", "")).append(". "));
                if (facts.size() > 5) {
                    sb.append("And ").append(facts.size() - 5).append(" more things. ");
                }
            }
            if (summaries > 0) {
                sb.append("Also ").append(summaries).append(summaries == 1 ? " conversation summary. " : " conversation summaries. ");
            }
        }
        sb.append("Everything is also shown on the screen, where you can delete individual entries.");
        sendMyData(p.personId());
        say(sb.toString(), DialogState.CONVERSATION, false);
    }

    private void askForget() {
        Identity p = person;
        if (p == null || !p.known()) {
            say("I haven't stored anything about you – there is nothing to delete.", DialogState.CONVERSATION, false);
            return;
        }
        awaitingForgetConfirmation = true;
        say("Do you really want me to delete everything about you – profile, face features, memories and conversations? "
                + "Say yes to confirm.", DialogState.FORGET, false);
    }

    private void confirmForget(boolean yes) {
        Identity p = person;
        if (!yes || p == null || !p.known()) {
            say("Okay, I won't delete anything.", DialogState.CONVERSATION, false);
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
        say("Done. I have deleted everything about you. To me you are now a guest.", DialogState.CONVERSATION, false);
        log.info("Person deleted completely on request");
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
            log.warn("Could not load person data: {}", e.getMessage());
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
                log.warn("Speech synthesis failed: {}", e.getMessage());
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
            log.info("Turn {}: STT {} ms, LLM first token {} ms, first audio {} ms, total {} ms",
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
        sink.send(new ServerMessage.StageClear()); // Bühne gehört zum Gespräch – für die nächste Person leer
        log.info(force ? "Conversation ended" : "Conversation ended after silence");
    }

    private void summarize(long personId, Instant start, List<ChatMessage> transcript) {
        String summary = null;
        if (memoryConfig.summarize()) {
            try {
                String name = personal.person(personId).map(PersonRepository.Person::name).orElse("the person");
                var sb = new StringBuilder();
                for (ChatMessage m : transcript) {
                    if ("user".equals(m.role())) {
                        sb.append(name).append(": ").append(m.content()).append('\n');
                    } else if ("assistant".equals(m.role())) {
                        sb.append("Assistant: ").append(m.content()).append('\n');
                    }
                }
                String result = llm.streamChat(List.of(
                        ChatMessage.system("Summarize the following conversation in at most three short sentences in English. "
                                + "Only keep what is useful for future conversations with " + name + ": wishes, "
                                + "agreements, facts about the person. Write in the third person. If none of that "
                                + "occurs, answer only with the word NOTHING."),
                        ChatMessage.user(sb.toString())), d -> { }, new CancelToken()).strip();
                if (!result.isBlank() && !result.toUpperCase(Locale.ENGLISH).startsWith("NOTHING")) {
                    summary = result;
                }
            } catch (Exception e) {
                log.warn("Summary failed: {}", e.getMessage());
            }
        }
        try {
            personal.saveConversation(personId, start, Instant.now(), summary);
        } catch (RuntimeException e) {
            log.warn("Could not save conversation: {}", e.getMessage());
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
