package de.officecompanion.tts;

/** Austauschbare Sprachausgabe (Piper, Kokoro, …). */
public interface TtsEngine {

    /** Anzeigename, z. B. "Piper · de_DE-thorsten-high". */
    String name();

    /** Erste Synthese vorab, damit die erste echte Antwort nicht auf das Laden wartet. */
    void warmUp() throws Exception;

    /** Wandelt einen Satz in eine WAV-Datei (im Speicher) um. */
    byte[] synthesizeWav(String text) throws Exception;
}
