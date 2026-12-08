package de.officecompanion.speech;

/** Spracherkennung: Audio rein, Text raus. */
public interface SttClient {

    /**
     * @param pcm16k PCM, 16 kHz, mono, 16 bit little endian. Wird nach dem Aufruf nicht weiter verwendet.
     * @return erkannter Text, bereinigt; leer, wenn nichts Sinnvolles erkannt wurde
     */
    String transcribe(byte[] pcm16k) throws Exception;
}
