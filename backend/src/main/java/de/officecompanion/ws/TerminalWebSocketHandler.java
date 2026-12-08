package de.officecompanion.ws;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.officecompanion.api.PersonDataChanged;
import de.officecompanion.dialog.ClientSink;
import de.officecompanion.dialog.ConversationSession;
import de.officecompanion.dialog.ConversationSessionFactory;
import de.officecompanion.config.LocalOnlyGuard;
import de.officecompanion.config.OfficeCompanionProperties;
import de.officecompanion.demo.DemoFactory;
import de.officecompanion.face.FaceService;
import de.officecompanion.face.Identity;
import de.officecompanion.face.Vision;
import de.officecompanion.face.VisionSession;
import de.officecompanion.process.ServiceStatusChanged;
import de.officecompanion.process.ServiceSupervisor;
import de.officecompanion.weather.WebRelay;
import de.officecompanion.ws.protocol.BinaryFrameType;
import de.officecompanion.ws.protocol.ClientMessage;
import de.officecompanion.ws.protocol.ServerMessage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;

/** Zentraler WebSocket-Endpunkt für das Electron-Frontend. */
@Component
public class TerminalWebSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(TerminalWebSocketHandler.class);
    private static final String SERVER_VERSION = "1.0.0";
    private static final int SEND_TIME_LIMIT_MS = 10_000;
    private static final int SEND_BUFFER_LIMIT_BYTES = 16 * 1024 * 1024;

    private final ObjectMapper objectMapper;
    private final ConversationSessionFactory conversations;
    private final ServiceSupervisor supervisor;
    private final FaceService faces;
    private final WebRelay relay;
    private final DemoFactory demo;
    /** Hinweis, wenn das Sprachmodell (nur zum Testen) bei Google läuft; sonst null. */
    private final String cloudNotice;
    private final Map<String, Connection> connections = new ConcurrentHashMap<>();

    /** @param demo im Demo-Modus Simulation und Drehbuch, sonst null */
    private record Connection(WebSocketSession socket, ConversationSession conversation, Vision vision,
                              WebRelay.Frontend relay, DemoFactory.Session demo) {
    }

    public TerminalWebSocketHandler(ObjectMapper objectMapper, ConversationSessionFactory conversations,
                                    ServiceSupervisor supervisor, FaceService faces, WebRelay relay, DemoFactory demo,
                                    OfficeCompanionProperties props, @Value("${OC_CLOUD_LLM:false}") boolean cloudLlm) {
        this.cloudNotice = cloudLlm && LocalOnlyGuard.isGoogleGemini(props.llm().baseUrl())
                ? "Test setup: the language model runs in the cloud (Google Gemini, " + props.llm().model()
                        + "). What is said leaves this computer – for testing and demos only."
                : null;
        this.demo = demo;
        this.relay = relay;
        this.faces = faces;
        this.objectMapper = objectMapper;
        this.conversations = conversations;
        this.supervisor = supervisor;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        // Thread-sicher: LLM-Text und TTS-Audio werden aus verschiedenen Threads gesendet.
        var socket = new ConcurrentWebSocketSessionDecorator(session, SEND_TIME_LIMIT_MS, SEND_BUFFER_LIMIT_BYTES);
        // Im Demo-Modus sieht das Drehbuch alle Nachrichten an die App (wann der Assistent fertig ist usw.).
        AtomicReference<Consumer<ServerMessage>> observer = new AtomicReference<>(m -> { });
        var conversation = conversations.create(new ClientSink() {
            @Override
            public void send(ServerMessage message) {
                TerminalWebSocketHandler.this.send(socket, message);
                observer.get().accept(message);
            }

            @Override
            public void sendAudio(int turnId, byte[] wav) {
                TerminalWebSocketHandler.this.sendAudio(socket, turnId, wav);
            }
        });
        var visionListener = new VisionSession.Listener() {
            @Override
            public void send(ServerMessage message) {
                TerminalWebSocketHandler.this.send(socket, message);
                observer.get().accept(message);
            }

            @Override
            public void onArrived(Identity identity) {
                conversation.onPersonArrived(identity);
            }

            @Override
            public void onLeft() {
                conversation.onPersonLeft();
            }

            @Override
            public void onIdentityChanged(Identity identity) {
                conversation.onPersonChanged(identity);
            }
        };
        DemoFactory.Session demoSession = null;
        Vision vision;
        if (demo.active()) {
            demoSession = demo.start(conversation, visionListener, message -> send(socket, message));
            observer.set(demoSession::observe);
            vision = demoSession.vision();
        } else {
            vision = new VisionSession(faces, visionListener);
        }
        conversation.setFaceCapture(vision);
        // Internetabfragen (Wetter) laufen über die zuletzt verbundene App.
        WebRelay.Frontend relayFrontend = (id, url) -> send(socket, new ServerMessage.WebFetch(id, url));
        relay.attach(relayFrontend);
        connections.put(session.getId(), new Connection(socket, conversation, vision, relayFrontend, demoSession));
        log.info("Frontend connected (session {}{})", session.getId(), demo.active() ? ", demo mode" : "");
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        Connection c = connections.get(session.getId());
        if (c == null) {
            return;
        }
        ClientMessage msg;
        try {
            msg = objectMapper.readValue(message.getPayload(), ClientMessage.class);
        } catch (JsonProcessingException e) {
            send(c.socket(), new ServerMessage.Error("Invalid message"));
            return;
        }

        switch (msg) {
            case ClientMessage.Hello hello -> {
                send(c.socket(), new ServerMessage.Welcome(session.getId(), SERVER_VERSION));
                send(c.socket(), new ServerMessage.Services(supervisor.statuses()));
                send(c.socket(), c.conversation().status());
                if (cloudNotice != null) {
                    send(c.socket(), new ServerMessage.Notice(cloudNotice));
                }
            }
            case ClientMessage.Ping ping -> send(c.socket(), new ServerMessage.Pong(ping.ts()));
            case ClientMessage.UserText userText -> c.conversation().onUserText(userText.text());
            case ClientMessage.SpeechStart ignored -> c.conversation().onSpeechStart();
            case ClientMessage.PlaybackDone done -> c.conversation().onPlaybackDone(done.turnId());
            case ClientMessage.Cancel ignored -> c.conversation().onCancel();
            case ClientMessage.ResetConversation ignored -> c.conversation().onReset();
            case ClientMessage.EnrollmentStart ignored -> c.conversation().onEnrollmentStart();
            case ClientMessage.EnrollmentConsent consent -> c.conversation().onEnrollmentConsent(consent.yes());
            case ClientMessage.EnrollmentCancel ignored -> c.conversation().onEnrollmentCancel();
            case ClientMessage.MyDataRequest ignored -> c.conversation().onMyDataRequest();
            case ClientMessage.DeleteMyMemory delete -> c.conversation().onDeleteMyMemory(delete.id());
            case ClientMessage.ForgetMe ignored -> c.conversation().onForgetMe();
            case ClientMessage.WebFetchResult r -> relay.complete(r.id(), r.status(), r.body(), r.error());
            case ClientMessage.Camera camera -> {
                c.vision().onCamera(camera.on());
                if (!camera.on()) {
                    c.conversation().onCameraOff();
                }
            }
        }
    }

    @Override
    protected void handleBinaryMessage(WebSocketSession session, BinaryMessage message) {
        Connection c = connections.get(session.getId());
        ByteBuffer payload = message.getPayload();
        if (c == null || !payload.hasRemaining()) {
            return;
        }
        BinaryFrameType type;
        try {
            type = BinaryFrameType.fromCode(payload.get());
        } catch (IllegalArgumentException e) {
            send(c.socket(), new ServerMessage.Error("Unknown binary frame"));
            return;
        }
        switch (type) {
            case UTTERANCE_AUDIO -> {
                byte[] pcm = new byte[payload.remaining()];
                payload.get(pcm);
                c.conversation().onUtterance(pcm);
            }
            case VIDEO_FRAME -> {
                byte[] jpeg = new byte[payload.remaining()];
                payload.get(jpeg);
                c.vision().onFrame(jpeg);
            }
            case TTS_AUDIO -> {
            }
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        Connection c = connections.remove(session.getId());
        if (c != null) {
            relay.detach(c.relay());
            if (c.demo() != null) {
                c.demo().close();
            }
            c.vision().close();
            c.conversation().close();
        }
        log.info("Frontend disconnected (session {}, {})", session.getId(), status);
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.warn("Transport error in session {}: {}", session.getId(), exception.getMessage());
    }

    /** Im Admin-Bereich wurden Personen geändert/gelöscht: Gesichter überall neu abgleichen. */
    @EventListener
    public void onPersonDataChanged(PersonDataChanged event) {
        connections.values().forEach(c -> c.vision().refreshIdentities());
    }

    @EventListener
    public void onServiceStatus(ServiceStatusChanged event) {
        var message = new ServerMessage.Services(event.services());
        connections.values().forEach(c -> send(c.socket(), message));
    }

    private void send(WebSocketSession session, ServerMessage message) {
        if (!session.isOpen()) {
            return;
        }
        try {
            session.sendMessage(new TextMessage(objectMapper.writeValueAsString(message)));
        } catch (IOException | IllegalStateException e) {
            log.warn("Sending to session {} failed: {}", session.getId(), e.getMessage());
        }
    }

    /** Binär: 1 Byte Typ, 4 Byte turnId (big endian), dann die WAV-Datei. */
    private void sendAudio(WebSocketSession session, int turnId, byte[] wav) {
        if (!session.isOpen()) {
            return;
        }
        ByteBuffer frame = ByteBuffer.allocate(5 + wav.length);
        frame.put(BinaryFrameType.TTS_AUDIO.code()).putInt(turnId).put(wav).flip();
        try {
            session.sendMessage(new BinaryMessage(frame));
        } catch (IOException | IllegalStateException e) {
            log.warn("Audio to session {} failed: {}", session.getId(), e.getMessage());
        }
    }
}
