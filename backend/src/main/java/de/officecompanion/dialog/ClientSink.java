package de.officecompanion.dialog;

import de.officecompanion.ws.protocol.ServerMessage;

/** Ausgabekanal einer Sitzung zum Frontend (in Tests ersetzbar). */
public interface ClientSink {

    void send(ServerMessage message);

    /** Schickt eine WAV-Datei einer Runde als Binärnachricht. */
    void sendAudio(int turnId, byte[] wav);
}
