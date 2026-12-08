package de.officecompanion.demo;

import de.officecompanion.config.OfficeCompanionProperties;
import de.officecompanion.dialog.ConversationSession;
import de.officecompanion.face.KnownFaces;
import de.officecompanion.face.Vision;
import de.officecompanion.face.VisionSession;
import de.officecompanion.process.ServiceSupervisor;
import de.officecompanion.tts.TtsEngine;
import de.officecompanion.ws.protocol.ServerMessage;
import java.util.Optional;
import java.util.function.Consumer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Baut für eine Verbindung im Demo-Modus die simulierte Kamera und das Drehbuch zusammen. */
@Component
public class DemoFactory {

    /** Simulierte Kamera und Drehbuch einer Verbindung. */
    public interface Session extends AutoCloseable {
        Vision vision();

        /** Jede Nachricht an die App – das Drehbuch reagiert darauf. */
        void observe(ServerMessage message);

        @Override
        void close();
    }

    private final DemoMode mode;
    private final KnownFaces knownFaces;
    private final OfficeCompanionProperties props;
    private final TtsEngine tts;
    private final ServiceSupervisor supervisor;

    public DemoFactory(DemoMode mode, ObjectProvider<KnownFaces> knownFaces, OfficeCompanionProperties props, TtsEngine tts,
                       ServiceSupervisor supervisor) {
        this.mode = mode;
        this.knownFaces = knownFaces.getIfAvailable(() -> (embedding, threshold) -> Optional.empty());
        this.props = props;
        this.tts = tts;
        this.supervisor = supervisor;
    }

    public boolean active() {
        return mode.active();
    }

    /**
     * @param listener wie bei der echten Kamera: Nachrichten und Ankommen/Gehen
     * @param client   Nachrichten direkt an die App (Beschriftung, Stimme der Besucherin)
     */
    public Session start(ConversationSession conversation, VisionSession.Listener listener, Consumer<ServerMessage> client) {
        var vision = new DemoVision(knownFaces, props.face(), listener);
        var director = new DemoDirector(conversation, vision, client, tts, supervisor::isReady, props.face().greetCooldown());
        return new Session() {
            @Override
            public Vision vision() {
                return vision;
            }

            @Override
            public void observe(ServerMessage message) {
                director.observe(message);
            }

            @Override
            public void close() {
                director.close();
                vision.close();
            }
        };
    }
}
