package de.officecompanion.speech;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Entfernt typische Whisper-Halluzinationen bei Stille oder Geräuschen
 * (z. B. "Thanks for watching!", "[Music]").
 */
public final class TranscriptFilter {

    private static final Pattern BRACKETED = Pattern.compile("\\[[^]]*]|\\([^)]*\\)|\\*[^*]*\\*");
    private static final Pattern NO_LETTERS = Pattern.compile("^[^\\p{L}\\p{N}]*$");
    private static final List<String> HALLUCINATIONS = List.of(
            "thanks for watching",
            "thank you for watching",
            "thank you so much for watching",
            "please subscribe to my channel",
            "don't forget to like and subscribe",
            "subtitles by the amara.org community",
            "transcription by castingwords",
            "music",
            "you");

    private TranscriptFilter() {
    }

    public static String clean(String raw) {
        if (raw == null) {
            return "";
        }
        String text = BRACKETED.matcher(raw).replaceAll(" ").replaceAll("\\s+", " ").strip();
        if (NO_LETTERS.matcher(text).matches()) {
            return "";
        }
        String normalized = text.toLowerCase(Locale.ENGLISH).replaceAll("[.!?,…]+$", "").strip();
        for (String h : HALLUCINATIONS) {
            // Lange, sehr spezifische Floskeln auch mit kurzem Anhang verwerfen; kurze nur bei exakter Übereinstimmung.
            boolean prefixMatch = h.length() >= 15 && normalized.startsWith(h) && normalized.length() < h.length() + 25;
            if (normalized.equals(h) || prefixMatch) {
                return "";
            }
        }
        return text;
    }
}
