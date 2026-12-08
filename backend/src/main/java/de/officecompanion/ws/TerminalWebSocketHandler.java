package de.officecompanion.ws;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.officecompanion.dialog.ClientSink;
import de.officecompanion.dialog.ConversationSession;
import de.officecompanion.dialog.ConversationSessionFactory;
import de.officecompanion.process.ServiceStatusChanged;
import de.officecompanion.process.ServiceSupervisor;
import de.officecompanion.ws.protocol.BinaryFrameType;
import de.officecompanion.ws.protocol.ClientMessage;
import de.officecompanion.ws.protocol.ServerMessage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
    private static final String SERVER_VERSION = "0.2.0";
    private static final int SEND_TIME_LIMIT_MS = 10_000;
    private static final int SEND_BUFFER_LIMIT_BYTES = 16 * 1024 * 1024;

    private final ObjectMapper objectMapper;
    private final ConversationSessionFactory conversations;
    private final ServiceSupervisor supervisor;
    private final Map<String, Connection> connections = new ConcurrentHashMap<>();

    private record Connection(WebSocketSession socket, ConversationSession conversation) {
    }

    public TerminalWebSocketHandler(ObjectMapper objectMapper, ConversationSessionFactory conversations,
                                    ServiceSupervisor supervisor) {
        this.objectMapper = objectMapper;
        this.conversations = conversations;
        this.supervisor = supervisor;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        // Thread-sicher: LLM-Text und TTS-Audio werden aus verschiedenen Threads gesendet.
        var socket = new ConcurrentWebSocketSessionDecorator(session, SEND_TIME_LIMIT_MS, SEND_BUFFER_LIMIT_BYTES);
        var conversation = conversations.create(new ClientSink() {
            @Override
            public void send(ServerMessage message) {
                TerminalWebSocketHandler.this.send(socket, message);
            }

            @Override
            public void sendAudio(int turnId, byte[] wav) {
                TerminalWebSocketHandler.this.sendAudio(socket, turnId, wav);
            }
        });
        connections.put(session.getId(), new Connection(socket, conversation));
        log.info("Frontend verbunden (Sitzung {})", session.getId());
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
            send(c.socket(), new ServerMessage.Error("Ungültige Nachricht"));
            return;
        }

        switch (msg) {
            case ClientMessage.Hello hello -> {
                send(c.socket(), new ServerMessage.Welcome(session.getId(), SERVER_VERSION));
                send(c.socket(), new ServerMessage.Services(supervisor.statuses()));
                send(c.socket(), c.conversation().status());
            }
            case ClientMessage.Ping ping -> send(c.socket(), new ServerMessage.Pong(ping.ts()));
            case ClientMessage.UserText userText -> c.conversation().onUserText(userText.text());
            case ClientMessage.SpeechStart ignored -> c.conversation().onSpeechStart();
            case ClientMessage.PlaybackDone done -> c.conversation().onPlaybackDone(done.turnId());
            case ClientMessage.Cancel ignored -> c.conversation().onCancel();
            case ClientMessage.ResetConversation ignored -> c.conversation().onReset();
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
            send(c.socket(), new ServerMessage.Error("Unbekannter Binär-Frame"));
            return;
        }
        switch (type) {
            case UTTERANCE_AUDIO -> {
                byte[] pcm = new byte[payload.remaining()];
                payload.get(pcm);
                c.conversation().onUtterance(pcm);
            }
            // Kamerabilder ab Schritt 3; bis dahin sofort verworfen.
            case VIDEO_FRAME, TTS_AUDIO -> {
            }
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        Connection c = connections.remove(session.getId());
        if (c != null) {
            c.conversation().close();
        }
        log.info("Frontend getrennt (Sitzung {}, {})", session.getId(), status);
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.warn("Transportfehler in Sitzung {}: {}", session.getId(), exception.getMessage());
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
            log.warn("Senden an Sitzung {} fehlgeschlagen: {}", session.getId(), e.getMessage());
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
            log.warn("Audio an Sitzung {} fehlgeschlagen: {}", session.getId(), e.getMessage());
        }
    }
}
