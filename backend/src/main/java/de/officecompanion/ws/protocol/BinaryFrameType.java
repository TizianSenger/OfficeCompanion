package de.officecompanion.ws.protocol;

/**
 * Binärnachrichten beginnen mit einem Byte, das den Inhalt kennzeichnet;
 * danach folgen die Nutzdaten.
 *
 * <ul>
 *   <li>{@code 0x01} Kamerabild (JPEG) – ab Schritt 3</li>
 *   <li>{@code 0x02} Fertige Äußerung (PCM 16 kHz mono, 16 bit LE) – ab Schritt 2</li>
 *   <li>{@code 0x03} TTS-Audio vom Backend (Server → Client) – ab Schritt 2</li>
 * </ul>
 *
 * Datenschutz: Binärdaten werden ausschließlich im Speicher verarbeitet und nie
 * persistiert oder geloggt.
 */
public enum BinaryFrameType {
    VIDEO_FRAME((byte) 0x01),
    UTTERANCE_AUDIO((byte) 0x02),
    TTS_AUDIO((byte) 0x03);

    private final byte code;

    BinaryFrameType(byte code) {
        this.code = code;
    }

    public byte code() {
        return code;
    }

    public static BinaryFrameType fromCode(byte code) {
        for (BinaryFrameType t : values()) {
            if (t.code == code) {
                return t;
            }
        }
        throw new IllegalArgumentException("Unbekannter Binär-Frame-Typ: " + code);
    }
}
