package de.officecompanion.dialog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.officecompanion.TestConfigs;
import de.officecompanion.face.Identity;
import de.officecompanion.llm.CancelToken;
import de.officecompanion.llm.ChatMessage;
import de.officecompanion.llm.LlmClient;
import de.officecompanion.llm.PromptBuilder;
import de.officecompanion.llm.ToolCall;
import de.officecompanion.llm.ToolSpec;
import de.officecompanion.tts.TtsEngine;
import de.officecompanion.ws.protocol.ServerMessage;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ConversationSessionTest {

    private final List<ServerMessage> messages = new CopyOnWriteArrayList<>();
    private final List<Integer> audioTurns = new CopyOnWriteArrayList<>();
    private final List<String> spoken = new CopyOnWriteArrayList<>();
    private final List<List<ChatMessage>> prompts = new CopyOnWriteArrayList<>();
    private final FakePersonalData personal = new FakePersonalData();
    private final ClientSink sink = new ClientSink() {
        @Override
        public void send(ServerMessage message) {
            messages.add(message);
        }

        @Override
        public void sendAudio(int turnId, byte[] wav) {
            audioTurns.add(turnId);
        }
    };
    private final TtsEngine tts = new TtsEngine() {
        @Override
        public String name() {
            return "fake";
        }

        @Override
        public void warmUp() {
        }

        @Override
        public byte[] synthesizeWav(String text) {
            spoken.add(text);
            return new byte[] {1, 2, 3};
        }
    };

    /** Kamera-Attrappe für das Kennenlernen. */
    static final class FakeCapture implements FaceCapture {
        volatile Consumer<float[]> sink;
        volatile boolean single = true;
        volatile int refreshed;

        @Override
        public void startCapture(Consumer<float[]> s) {
            sink = s;
        }

        @Override
        public void stopCapture() {
            sink = null;
        }

        @Override
        public void refreshIdentities() {
            refreshed++;
        }

        @Override
        public boolean singleFaceVisible() {
            return single;
        }
    }

    private final FakeCapture capture = new FakeCapture();
    private ConversationSession session;

    private ConversationSession session(LlmClient llm, String sttResult, Duration idle) {
        return session(llm, pcm -> sttResult, idle);
    }

    private ConversationSession session(LlmClient llm, de.officecompanion.speech.SttClient stt, Duration idle) {
        session = new ConversationSession(stt, llm, tts, new PromptBuilder(TestConfigs.assistantProps()), name -> true,
                personal, TestConfigs.conversation(idle), TestConfigs.face(), TestConfigs.memory(),
                Executors.newSingleThreadScheduledExecutor(), sink);
        session.setFaceCapture(capture);
        return session;
    }

    /** LLM, das die Antwort in Stücken liefert (und Zusammenfassungen mit festem Text beantwortet). */
    private LlmClient scripted(String... deltas) {
        return new LlmClient() {
            @Override
            public void warmUp() {
            }

            @Override
            public String streamChat(List<ChatMessage> msgs, Consumer<String> onDelta, CancelToken cancel) {
                if (msgs.getFirst().content().startsWith("Summarize")) {
                    return "Anna plant einen Urlaub in Spanien.";
                }
                prompts.add(msgs);
                var sb = new StringBuilder();
                for (String d : deltas) {
                    sb.append(d);
                    onDelta.accept(d);
                }
                return sb.toString();
            }
        };
    }

    @AfterEach
    void close() {
        if (session != null) {
            session.close();
        }
    }

    private <T extends ServerMessage> List<T> of(Class<T> type) {
        return messages.stream().filter(type::isInstance).map(type::cast).toList();
    }

    private void awaitTtsEnds(int n) {
        await().atMost(10, TimeUnit.SECONDS).until(() -> of(ServerMessage.TtsEnd.class).size() >= n);
    }

    private void awaitSpoken(String fragment) {
        await().atMost(10, TimeUnit.SECONDS).until(() -> spoken.stream().anyMatch(s -> s.contains(fragment)));
    }

    // ---- Sprachkette ---------------------------------------------------------------------------

    @Test
    void utteranceRunsWholeChainAndSpeaksSentenceBySentence() {
        var s = session(scripted("Hallo ", "Anna! Wie ", "kann ich ", "helfen?"), "Hallo Companion", Duration.ofMinutes(1));
        s.onUtterance(new byte[32_000]);

        awaitTtsEnds(1);
        assertThat(of(ServerMessage.Transcript.class)).singleElement()
                .extracting(ServerMessage.Transcript::text).isEqualTo("Hallo Companion");
        assertThat(spoken).containsExactly("Hallo Anna!", "Wie kann ich helfen?");
        assertThat(audioTurns).containsExactly(1, 1);
        assertThat(of(ServerMessage.AssistantText.class)).last()
                .satisfies(a -> assertThat(a.done()).isTrue())
                .satisfies(a -> assertThat(a.text()).isEqualTo("Hallo Anna! Wie kann ich helfen?"));
        assertThat(of(ServerMessage.Status.class)).extracting(ServerMessage.Status::activity)
                .containsSubsequence(Activity.THINKING, Activity.SPEAKING);
        assertThat(of(ServerMessage.Metrics.class)).singleElement()
                .satisfies(m -> assertThat(m.firstAudioMs()).isNotNull());

        s.onPlaybackDone(1);
        assertThat(s.status().activity()).isEqualTo(Activity.IDLE);
        assertThat(s.status().dialogState()).isEqualTo(DialogState.CONVERSATION);
    }

    @Test
    void historyIsPassedToNextTurn() {
        var s = session(scripted("Antwort eins."), "Frage", Duration.ofMinutes(1));
        s.onUserText("Erste Frage");
        awaitTtsEnds(1);
        s.onUserText("Zweite Frage");
        awaitTtsEnds(2);

        assertThat(prompts.get(1)).extracting(ChatMessage::content)
                .containsSequence("Erste Frage", "Antwort eins.", "Zweite Frage");
        assertThat(prompts.get(1).getFirst().content()).startsWith("Du bist Companion.");
    }

    @Test
    void silenceProducesNoAnswer() {
        var s = session(scripted("Sollte nicht kommen."), "", Duration.ofMinutes(1));
        s.onUtterance(new byte[32_000]);
        await().atMost(5, TimeUnit.SECONDS).until(() -> s.status().activity() == Activity.IDLE
                && !of(ServerMessage.Status.class).isEmpty());
        assertThat(of(ServerMessage.Transcript.class)).isEmpty();
        assertThat(prompts).isEmpty();
    }

    @Test
    void bargeInCancelsAndMergesUnansweredText() throws Exception {
        var started = new CountDownLatch(1);
        LlmClient slow = new LlmClient() {
            @Override
            public void warmUp() {
            }

            @Override
            public String streamChat(List<ChatMessage> msgs, Consumer<String> onDelta, CancelToken cancel) throws Exception {
                prompts.add(msgs);
                if (prompts.size() == 1) {
                    started.countDown();
                    while (!cancel.isCancelled()) {
                        Thread.sleep(10);
                    }
                    return "";
                }
                onDelta.accept("Morgen wird es sonnig.");
                return "Morgen wird es sonnig.";
            }
        };
        var texts = new java.util.ArrayDeque<>(List.of("Wie wird das Wetter", "morgen in Berlin?"));
        var s = session(slow, pcm -> texts.poll(), Duration.ofMinutes(1));

        s.onUtterance(new byte[32_000]);
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
        s.onSpeechStart();
        s.onUtterance(new byte[32_000]);

        awaitTtsEnds(1);
        assertThat(of(ServerMessage.StopAudio.class)).extracting(ServerMessage.StopAudio::turnId).containsExactly(1);
        assertThat(prompts.get(1).getLast().content()).isEqualTo("Wie wird das Wetter morgen in Berlin?");
        assertThat(audioTurns).containsOnly(2);
    }

    @Test
    void idleTimeoutEndsConversationAndForgetsHistory() {
        var s = session(scripted("Ok."), "x", Duration.ofMillis(200));
        s.onUserText("Merk dir das");
        awaitTtsEnds(1);
        s.onPlaybackDone(1);
        await().atMost(5, TimeUnit.SECONDS).until(() -> s.status().dialogState() == DialogState.IDLE);

        s.onUserText("Neue Frage");
        awaitTtsEnds(2);
        assertThat(prompts.get(1)).hasSize(2); // System + neue Frage, kein alter Verlauf
    }

    // ---- Anwesenheit -----------------------------------------------------------------------------

    @Test
    void guestIsGreetedOnceAndGuestHintGoesIntoPrompt() {
        var s = session(scripted("Gern."), "x", Duration.ofMinutes(1));
        s.onPersonArrived(Identity.GUEST);
        awaitTtsEnds(1);
        assertThat(spoken).containsExactly("Hello guest!");
        assertThat(of(ServerMessage.Status.class)).extracting(ServerMessage.Status::dialogState).contains(DialogState.GREETING);
        s.onPlaybackDone(1);

        s.onPersonLeft();
        s.onPersonArrived(Identity.GUEST); // innerhalb der Wartezeit: keine zweite Begrüßung
        s.onUserText("Hilfst du mir?");
        awaitTtsEnds(2);
        assertThat(spoken).containsExactly("Hello guest!", "Gern.");
        assertThat(prompts.getLast().getFirst().content()).contains("guest");
        assertThat(personal.conversations).isEmpty(); // über Gäste wird nichts gespeichert
    }

    @Test
    void personLeavingCancelsAnswerAndForgetsHistory() throws Exception {
        var started = new CountDownLatch(1);
        LlmClient slow = new LlmClient() {
            @Override
            public void warmUp() {
            }

            @Override
            public String streamChat(List<ChatMessage> msgs, Consumer<String> onDelta, CancelToken cancel) throws Exception {
                prompts.add(msgs);
                if (prompts.size() == 1) {
                    onDelta.accept("Erster Satz. ");
                    return "Erster Satz.";
                }
                started.countDown();
                while (!cancel.isCancelled()) {
                    Thread.sleep(10);
                }
                return "";
            }
        };
        var s = session(slow, "x", Duration.ofMinutes(1));
        s.onUserText("Frage eins");
        awaitTtsEnds(1);
        s.onUserText("Frage zwei");
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

        s.onPersonLeft();
        await().atMost(5, TimeUnit.SECONDS).until(() -> s.status().dialogState() == DialogState.IDLE);
        assertThat(of(ServerMessage.StopAudio.class)).extracting(ServerMessage.StopAudio::turnId).contains(2);

        s.onUserText("Neue Person");
        await().atMost(5, TimeUnit.SECONDS).until(() -> prompts.size() == 3);
        assertThat(prompts.get(2)).hasSize(2); // System + neue Frage: nichts vom vorherigen Gespräch
    }

    // ---- Kennenlernen ------------------------------------------------------------------------------

    @Test
    void enrollmentWithClearYesSavesPersonConsentAndFaceVectors() {
        var s = session(scripted("–"), "x", Duration.ofMinutes(1));
        s.onPersonArrived(Identity.GUEST);
        awaitTtsEnds(1);

        s.onUserText("Hey, get to know me!");
        awaitSpoken("Do you agree?");
        assertThat(spoken).anyMatch(t -> t.contains("no photos"));
        assertThat(of(ServerMessage.Enrollment.class)).first().satisfies(e -> {
            assertThat(e.stage()).isEqualTo("consent");
            assertThat(e.notice()).contains("vector of numbers");
        });

        s.onUserText("Yes.");
        awaitSpoken("What's your name?");
        s.onUserText("My name is Anna Schmidt.");
        awaitSpoken("I understood Anna Schmidt.");
        s.onUserText("Yes, exactly.");
        awaitSpoken("What's your role");
        s.onUserText("I work here as a developer.");
        awaitSpoken("Please look straight into the camera.");
        await().atMost(5, TimeUnit.SECONDS).until(() -> capture.sink != null);

        // 8 Aufnahmen derselben Person aus leicht unterschiedlichen Winkeln
        for (int i = 0; i < 8; i++) {
            float[] v = new float[512];
            v[0] = 1f;
            v[1 + i] = 0.2f;
            capture.sink.accept(de.officecompanion.face.ArcFaceEmbedder.normalize(v));
            sleep(EnrollmentFlow.SAMPLE_SPACING_MS + 30);
        }
        awaitSpoken("From now on I'll recognize you."); // feste Texte werden satzweise gesprochen
        assertThat(spoken).contains("Thank you, Anna Schmidt!");
        assertThat(personal.enrolled).singleElement().satisfies(e -> {
            assertThat(e.name()).isEqualTo("Anna Schmidt");
            assertThat(e.role()).isEqualTo("Developer");
            assertThat(e.consent().answer()).isEqualTo("Yes.");
            assertThat(e.consent().noticeVersion()).isEqualTo(ConsentNotice.VERSION);
            assertThat(e.consent().question()).contains("vector of numbers").contains("yes or no");
            assertThat(e.vectors()).hasSize(8);
        });
        assertThat(capture.sink).isNull();
        assertThat(capture.refreshed).isEqualTo(1);
        assertThat(spoken).anyMatch(t -> t.contains("slightly to the left"));
        assertThat(of(ServerMessage.Enrollment.class)).last().extracting(ServerMessage.Enrollment::stage).isEqualTo("done");
    }

    @Test
    void anythingButAClearYesAbortsAndSavesNothing() {
        var s = session(scripted("–"), "x", Duration.ofMinutes(1));
        s.onPersonArrived(Identity.GUEST);
        awaitTtsEnds(1);
        s.onUserText("Get to know me");
        awaitSpoken("Do you agree?");

        s.onUserText("Yes, but only briefly");
        awaitSpoken("then I won't store anything");
        assertThat(personal.enrolled).isEmpty();
        assertThat(capture.sink).isNull();
        assertThat(of(ServerMessage.Enrollment.class)).last().extracting(ServerMessage.Enrollment::stage).isEqualTo("aborted");

        // danach normales Gespräch
        s.onUserText("Wie geht es dir?");
        await().atMost(5, TimeUnit.SECONDS).until(() -> prompts.size() == 1);
    }

    @Test
    void enrollmentNeedsAVisibleFaceAndCanBeCancelled() {
        var s = session(scripted("–"), "x", Duration.ofMinutes(1));
        capture.single = false;
        s.onPersonArrived(Identity.GUEST);
        awaitTtsEnds(1);
        s.onUserText("Get to know me");
        awaitSpoken("For that I need to see you");
        assertThat(of(ServerMessage.Enrollment.class)).isEmpty();

        capture.single = true;
        s.onEnrollmentStart();
        awaitSpoken("Do you agree?");
        s.onEnrollmentConsent(true);
        awaitSpoken("What's your name?");
        s.onUserText("Cancel");
        awaitSpoken("I haven't stored anything");
        assertThat(personal.enrolled).isEmpty();
    }

    // ---- Auskunft und Löschen --------------------------------------------------------------------

    private Identity knownAnna() {
        long id = personal.addPerson("Anna", "Entwicklerin");
        return new Identity(true, id, "Anna", 0.8f);
    }

    @Test
    void whatDoYouKnowReadsEverythingAndShowsItOnScreen() {
        var s = session(scripted("–"), "x", Duration.ofMinutes(1));
        Identity anna = knownAnna();
        personal.remember(anna.personId(), "fakt", "Anna trinkt gern Tee.");
        s.onPersonArrived(anna);
        awaitTtsEnds(1);
        assertThat(spoken.getFirst()).startsWith("Hello Anna!");

        s.onUserText("What do you know about me?");
        awaitSpoken("This is what I have stored about you");
        assertThat(String.join(" ", spoken)).contains("Entwicklerin").contains("Anna trinkt gern Tee").contains("no photos");
        assertThat(of(ServerMessage.MyData.class)).singleElement().satisfies(d -> {
            assertThat(d.name()).isEqualTo("Anna");
            assertThat(d.memories()).hasSize(1);
        });
    }

    @Test
    void forgetMeAsksAndDeletesOnlyAfterClearYes() {
        var s = session(scripted("–"), "x", Duration.ofMinutes(1));
        Identity anna = knownAnna();
        s.onPersonArrived(anna);
        awaitTtsEnds(1);

        s.onUserText("Forget me");
        awaitSpoken("Do you really want me to delete everything");
        s.onUserText("No, better not");
        awaitSpoken("I won't delete anything");
        assertThat(personal.forgotten).isEmpty();

        s.onUserText("Please forget me");
        await().atMost(10, TimeUnit.SECONDS).until(() -> spoken.stream().filter(t -> t.contains("really want me to delete everything")).count() == 2);
        s.onUserText("Yes");
        awaitSpoken("I have deleted everything about you");
        assertThat(personal.forgotten).containsExactly(anna.personId());
        assertThat(capture.refreshed).isEqualTo(1);
        assertThat(personal.conversations).isEmpty(); // keine Zusammenfassung für gelöschte Person
    }

    // ---- Gedächtnis ------------------------------------------------------------------------------

    @Test
    void knownPersonGetsMemoriesInPromptAndToolsCanRemember() {
        LlmClient withTool = new LlmClient() {
            @Override
            public void warmUp() {
            }

            @Override
            public String streamChat(List<ChatMessage> msgs, Consumer<String> onDelta, CancelToken cancel) {
                return "Anna plant einen Urlaub.";
            }

            @Override
            public Result chat(List<ChatMessage> msgs, List<ToolSpec> tools, Consumer<String> onDelta, CancelToken cancel) {
                prompts.add(msgs);
                if (!"tool".equals(msgs.getLast().role())) {
                    // Bühne für alle; Gedächtnis nur für bekannte Personen (kein Wetter-Dienst im Test)
                    assertThat(tools).extracting(ToolSpec::name).containsExactly("show_on_stage", "merke_dir", "suche_erinnerung");
                    return new Result("", List.of(new ToolCall("c1", "merke_dir", Map.of("fakt", "Anna mag grünen Tee."))));
                }
                assertThat(msgs.getLast().content()).isEqualTo("Saved.");
                onDelta.accept("Alles klar, merke ich mir.");
                return new Result("Alles klar, merke ich mir.", List.of());
            }
        };
        var s = session(withTool, "x", Duration.ofMinutes(1));
        Identity anna = knownAnna();
        personal.remember(anna.personId(), "fakt", "Anna arbeitet im dritten Stock.");
        s.onPersonArrived(anna);
        awaitTtsEnds(1);

        s.onUserText("Merk dir bitte, dass ich grünen Tee mag.");
        awaitSpoken("Alles klar, merke ich mir.");
        String system = prompts.getFirst().getFirst().content();
        assertThat(system).contains("Anna (Entwicklerin)").contains("Anna arbeitet im dritten Stock.");
        assertThat(personal.memories).extracting(m -> m.text()).contains("Anna mag grünen Tee.");
        assertThat(of(ServerMessage.Notice.class)).extracting(ServerMessage.Notice::text).contains("Remembered: Anna mag grünen Tee.");

        // Gesprächsende: Zusammenfassung wird gespeichert
        s.onPersonLeft();
        await().atMost(5, TimeUnit.SECONDS).until(() -> !personal.conversations.isEmpty());
        assertThat(personal.conversations.getFirst().summary()).isEqualTo("Anna plant einen Urlaub.");
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
