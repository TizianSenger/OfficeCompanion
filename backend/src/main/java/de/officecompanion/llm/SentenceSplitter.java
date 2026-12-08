package de.officecompanion.llm;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Zerlegt den gestreamten LLM-Text in vorlesbare Sätze, damit die Sprachausgabe schon nach dem
 * ersten fertigen Satz beginnen kann.
 *
 * <p>Ein Satz endet an . ! ? … oder einem Zeilenumbruch, gefolgt von Leerraum. Englische Abkürzungen
 * ("e.g.", "Dr.", "Mr.") beenden keinen Satz, ebenso wenig Dezimalzahlen ("3.5"). Ist der erste Satz sehr
 * lang, wird er früher an einem Komma geteilt, um die Latenz klein zu halten.
 */
public final class SentenceSplitter {

    private static final Set<String> ABBREVIATIONS = Set.of(
            "mr", "mrs", "ms", "dr", "prof", "st", "jr", "sr", "vs", "etc", "e", "i", "g", "inc", "ltd", "co", "corp",
            "approx", "dept", "est", "no", "vol", "fig", "min", "max", "mt", "ft", "u", "s", "a", "p", "m");
    private static final int FIRST_CHUNK_SOFT_LIMIT = 50;
    private static final int MIN_SENTENCE_CHARS = 2;

    private final StringBuilder buffer = new StringBuilder();
    private boolean firstEmitted;

    /** Fügt ein Textstück hinzu und gibt alle dadurch fertig gewordenen Sätze zurück. */
    public List<String> add(String delta) {
        buffer.append(delta);
        var out = new ArrayList<String>();
        int start = 0;
        for (int i = 0; i < buffer.length(); i++) {
            char c = buffer.charAt(i);
            boolean atEnd = i + 1 >= buffer.length();
            if (atEnd) {
                break; // was danach kommt, ist noch unbekannt
            }
            char next = buffer.charAt(i + 1);
            boolean boundary = false;
            if (c == '\n') {
                boundary = true;
            } else if ((c == '.' || c == '!' || c == '?' || c == '…') && Character.isWhitespace(next)) {
                boundary = c != '.' || !isAbbreviation(start, i);
            } else if (!firstEmitted && (c == ',' || c == ';' || c == ':') && Character.isWhitespace(next)
                    && i - start >= FIRST_CHUNK_SOFT_LIMIT) {
                boundary = true;
            }
            if (boundary) {
                emit(out, buffer.substring(start, i + 1));
                start = i + 1;
            }
        }
        buffer.delete(0, start);
        return out;
    }

    /** Gibt den Rest am Ende der Antwort zurück (oder nichts). */
    public List<String> flush() {
        var out = new ArrayList<String>();
        emit(out, buffer.toString());
        buffer.setLength(0);
        return out;
    }

    private void emit(List<String> out, String sentence) {
        String s = sentence.strip();
        if (s.length() >= MIN_SENTENCE_CHARS && s.chars().anyMatch(Character::isLetterOrDigit)) {
            out.add(s);
            firstEmitted = true;
        }
    }

    /** Prüft das Wort vor dem Punkt an Position {@code dot}: eine Abkürzung, auf die kleingeschrieben weitergeht? */
    private boolean isAbbreviation(int sentenceStart, int dot) {
        int wordStart = dot;
        while (wordStart > sentenceStart && Character.isLetter(buffer.charAt(wordStart - 1))) {
            wordStart--;
        }
        String word = buffer.substring(wordStart, dot).toLowerCase(Locale.ENGLISH);
        if (word.isEmpty() || !ABBREVIATIONS.contains(word)) {
            return false;
        }
        // Einbuchstabige Wörter ("a", "I") nur als Abkürzung, wenn davor ein Punkt steht ("e.g.", "a.m.")
        if (word.length() == 1 && (wordStart == 0 || buffer.charAt(wordStart - 1) != '.')) {
            return false;
        }
        return true;
    }
}
