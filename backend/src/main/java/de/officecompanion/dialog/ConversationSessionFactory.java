package de.officecompanion.dialog;

import de.officecompanion.config.OfficeCompanionProperties;
import de.officecompanion.llm.LlmClient;
import de.officecompanion.llm.PromptBuilder;
import de.officecompanion.process.ServiceSupervisor;
import de.officecompanion.speech.SttClient;
import de.officecompanion.tts.TtsEngine;
import de.officecompanion.weather.WeatherService;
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
    private final PersonalData personal;
    private final OfficeCompanionProperties props;
    private final WeatherService weather;
    private final ScheduledExecutorService scheduler =
            Executors.newScheduledThreadPool(1, Thread.ofVirtual().name("conversation-timer").factory());

    public ConversationSessionFactory(SttClient stt, LlmClient llm, TtsEngine tts, PromptBuilder prompts,
                                      ServiceSupervisor supervisor, PersonalData personal, OfficeCompanionProperties props,
                                      WeatherService weather) {
        this.stt = stt;
        this.llm = llm;
        this.tts = tts;
        this.prompts = prompts;
        this.supervisor = supervisor;
        this.personal = personal;
        this.props = props;
        this.weather = weather;
    }

    public ConversationSession create(ClientSink sink) {
        var session = new ConversationSession(stt, llm, tts, prompts, supervisor::isReady, personal, props.conversation(),
                props.face(), props.memory(), scheduler, sink);
        session.setWeather(weather);
        return session;
    }

    @PreDestroy
    public void shutdown() {
        scheduler.shutdownNow();
    }
}
