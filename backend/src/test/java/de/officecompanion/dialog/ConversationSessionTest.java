package de.officecompanion.dialog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.officecompanion.TestConfigs;
import de.officecompanion.llm.ChatMessage;
import de.officecompanion.llm.LlmClient;
import de.officecompanion.llm.PromptBuilder;
import de.officecompanion.tts.TtsEngine;
import de.officecompanion.ws.protocol.ServerMessage;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ConversationSessionTest {

    private final List<ServerMessage> messages = new CopyOnWriteArrayList<>();
    private final List<Integer> audioTurns = new CopyOnWriteArrayList<>();
    private final List<String> spoken = new CopyOnWriteArrayList<>();
    private final List<List<ChatMessage>> prompts = new CopyOnWriteArrayList<>();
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
        public String name() {
            return "fake";
        }

        public void warmUp() {
        }

        public byte[] synthesizeWav(String text) {
            spoken.add(text);
            return new byte[] {1, 2, 3};
        }
    };
    private ConversationSession session;

    private ConversationSession session(LlmClient llm, String sttResult, Duration idle) {
        session = new ConversationSession(pcm -> sttResult, llm, tts,
                new PromptBuilder(TestConfigs.assistantProps()), name -> true,
                TestConfigs.conversation(idle), TestConfigs.face(), Executors.newSingleThreadScheduledExecutor(), sink);
        return session;
    }

    /** LLM, das die Antwort in Stücken liefert. */
    private LlmClient scripted(String... deltas) {
        return new LlmClient() {
            public void warmUp() {
            }

            public String streamChat(List<ChatMessage> msgs, java.util.function.Consumer<String> onDelta,
                                     de.officecompanion.llm.CancelToken cancel) {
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

    @Test
    void utteranceRunsWholeChainAndSpeaksSentenceBySentence() {
        var s = session(scripted("Hallo ", "Anna! Wie ", "kann ich ", "helfen?"), "Hallo Companion", Duration.ofMinutes(1));
        s.onUtterance(new byte[32_000]);

        await().atMost(5, TimeUnit.SECONDS).until(() -> !of(ServerMessage.TtsEnd.class).isEmpty());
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
        await().atMost(5, TimeUnit.SECONDS).until(() -> of(ServerMessage.TtsEnd.class).size() == 1);
        s.onUserText("Zweite Frage");
        await().atMost(5, TimeUnit.SECONDS).until(() -> of(ServerMessage.TtsEnd.class).size() == 2);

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
            public void warmUp() {
            }

            public String streamChat(List<ChatMessage> msgs, java.util.function.Consumer<String> onDelta,
                                     de.officecompanion.llm.CancelToken cancel) throws Exception {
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
        session = new ConversationSession(pcm -> texts.poll(), slow, tts, new PromptBuilder(TestConfigs.assistantProps()),
                name -> true, TestConfigs.conversation(Duration.ofMinutes(1)), TestConfigs.face(), Executors.newSingleThreadScheduledExecutor(), sink);

        session.onUtterance(new byte[32_000]);
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
        session.onSpeechStart();
        session.onUtterance(new byte[32_000]);

        await().atMost(5, TimeUnit.SECONDS).until(() -> !of(ServerMessage.TtsEnd.class).isEmpty());
        assertThat(of(ServerMessage.StopAudio.class)).extracting(ServerMessage.StopAudio::turnId).containsExactly(1);
        assertThat(prompts.get(1).getLast().content()).isEqualTo("Wie wird das Wetter morgen in Berlin?");
        assertThat(audioTurns).containsOnly(2);
    }

    @Test
    void guestIsGreetedOnceAndGuestHintGoesIntoPrompt() {
        var s = session(scripted("Gern."), "x", Duration.ofMinutes(1));
        s.onPersonArrived(de.officecompanion.face.Identity.GUEST);
        await().atMost(5, TimeUnit.SECONDS).until(() -> !of(ServerMessage.TtsEnd.class).isEmpty());
        assertThat(spoken).containsExactly("Hallo Gast!");
        assertThat(of(ServerMessage.Status.class)).extracting(ServerMessage.Status::dialogState).contains(DialogState.GREETING);
        s.onPlaybackDone(1);

        s.onPersonLeft();
        s.onPersonArrived(de.officecompanion.face.Identity.GUEST); // innerhalb der Wartezeit: keine zweite Begrüßung
        s.onUserText("Hilfst du mir?");
        await().atMost(5, TimeUnit.SECONDS).until(() -> of(ServerMessage.TtsEnd.class).size() == 2);
        assertThat(spoken).containsExactly("Hallo Gast!", "Gern.");
        assertThat(prompts.getLast().getFirst().content()).contains("Gast");
    }

    @Test
    void personLeavingCancelsAnswerAndForgetsHistory() throws Exception {
        var started = new CountDownLatch(1);
        LlmClient slow = new LlmClient() {
            public void warmUp() {
            }

            public String streamChat(List<ChatMessage> msgs, java.util.function.Consumer<String> onDelta,
                                     de.officecompanion.llm.CancelToken cancel) throws Exception {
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
        await().atMost(5, TimeUnit.SECONDS).until(() -> !of(ServerMessage.TtsEnd.class).isEmpty());
        s.onUserText("Frage zwei");
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

        s.onPersonLeft();
        await().atMost(5, TimeUnit.SECONDS).until(() -> s.status().dialogState() == DialogState.IDLE);
        assertThat(of(ServerMessage.StopAudio.class)).extracting(ServerMessage.StopAudio::turnId).contains(2);

        s.onUserText("Neue Person");
        await().atMost(5, TimeUnit.SECONDS).until(() -> prompts.size() == 3);
        assertThat(prompts.get(2)).hasSize(2); // System + neue Frage: nichts vom vorherigen Gespräch
    }

    @Test
    void idleTimeoutEndsConversationAndForgetsHistory() {
        var s = session(scripted("Ok."), "x", Duration.ofMillis(200));
        s.onUserText("Merk dir das");
        await().atMost(5, TimeUnit.SECONDS).until(() -> !of(ServerMessage.TtsEnd.class).isEmpty());
        s.onPlaybackDone(1);
        await().atMost(5, TimeUnit.SECONDS).until(() -> s.status().dialogState() == DialogState.IDLE);

        s.onUserText("Neue Frage");
        await().atMost(5, TimeUnit.SECONDS).until(() -> of(ServerMessage.TtsEnd.class).size() == 2);
        assertThat(prompts.get(1)).hasSize(2); // System + neue Frage, kein alter Verlauf
    }
}
