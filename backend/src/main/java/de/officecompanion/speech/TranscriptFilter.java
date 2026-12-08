package de.officecompanion.speech;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Entfernt typische Whisper-Halluzinationen bei Stille oder Geräuschen
 * (z. B. "Untertitel im Auftrag des ZDF", "[Musik]").
 */
public final class TranscriptFilter {

    private static final Pattern BRACKETED = Pattern.compile("\\[[^]]*]|\\([^)]*\\)|\\*[^*]*\\*");
    private static final Pattern NO_LETTERS = Pattern.compile("^[^\\p{L}\\p{N}]*$");
    private static final List<String> HALLUCINATIONS = List.of(
            "untertitel im auftrag des zdf",
            "untertitel der amara.org-community",
            "untertitelung des zdf",
            "untertitel von stephanie geiges",
            "copyright wdr",
            "vielen dank fürs zuschauen",
            "vielen dank für's zuschauen",
            "danke fürs zuschauen",
            "swr 2021",
            "musik");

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
        String normalized = text.toLowerCase(Locale.GERMAN).replaceAll("[.!?,…]+$", "").strip();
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
