package de.officecompanion.dialog;

import de.officecompanion.config.OfficeCompanionProperties;
import de.officecompanion.llm.LlmClient;
import de.officecompanion.llm.PromptBuilder;
import de.officecompanion.process.ServiceSupervisor;
import de.officecompanion.speech.SttClient;
import de.officecompanion.tts.TtsEngine;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import org.springframework.stereotype.Component;

/** Erzeugt pro WebSocket-Verbindung eine {@link ConversationSession}. */
@Component
public class ConversationSessionFactory {

    private final SttClient stt;
    private final LlmClient llm;
    private final TtsEngine tts;
    private final PromptBuilder prompts;
    private final ServiceSupervisor supervisor;
    private final OfficeCompanionProperties props;
    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("conversation-timer").factory());

    public ConversationSessionFactory(SttClient stt, LlmClient llm, TtsEngine tts, PromptBuilder prompts,
                                      ServiceSupervisor supervisor, OfficeCompanionProperties props) {
        this.stt = stt;
        this.llm = llm;
        this.tts = tts;
        this.prompts = prompts;
        this.supervisor = supervisor;
        this.props = props;
    }

    public ConversationSession create(ClientSink sink) {
        return new ConversationSession(stt, llm, tts, prompts, supervisor::isReady, props.conversation(), props.face(),
                scheduler, sink);
    }

    @PreDestroy
    public void shutdown() {
        scheduler.shutdownNow();
    }
}
