package de.officecompanion.llm;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Zerlegt den gestreamten LLM-Text in vorlesbare Sätze, damit die Sprachausgabe schon nach dem
 * ersten fertigen Satz beginnen kann.
 *
 * <p>Ein Satz endet an . ! ? … oder einem Zeilenumbruch, gefolgt von Leerraum. Abkürzungen
 * ("z. B.", "Dr.") und Ordnungszahlen ("3. Mai") beenden keinen Satz. Ist der erste Satz sehr lang,
 * wird er früher an einem Komma geteilt, um die Latenz klein zu halten.
 */
public final class SentenceSplitter {

    private static final Set<String> ABBREVIATIONS = Set.of(
            "z", "b", "bzw", "ca", "dr", "prof", "nr", "str", "usw", "vgl", "evtl", "ggf", "inkl", "bspw",
            "etc", "d", "h", "u", "a", "s", "o", "mio", "mrd", "hr", "fr", "tel", "abs", "min", "max", "sog");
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
                boundary = c != '.' || !isAbbreviationOrOrdinal(start, i);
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

    /** Prüft das Wort vor dem Punkt an Position {@code dot}. */
    private boolean isAbbreviationOrOrdinal(int sentenceStart, int dot) {
        int wordStart = dot;
        while (wordStart > sentenceStart && Character.isLetterOrDigit(buffer.charAt(wordStart - 1))) {
            wordStart--;
        }
        String word = buffer.substring(wordStart, dot);
        if (word.isEmpty()) {
            return false;
        }
        if (word.chars().allMatch(Character::isDigit)) {
            // "am 3. Mai" ist eine Ordnungszahl, "Das kostet 3." am Satzende dagegen nicht:
            // Ordnungszahl nur, wenn danach ein Kleinbuchstabe oder ein Monatsname folgt.
            return nextWordLooksLikeContinuation(dot);
        }
        return ABBREVIATIONS.contains(word.toLowerCase(Locale.GERMAN));
    }

    private boolean nextWordLooksLikeContinuation(int dot) {
        int i = dot + 1;
        while (i < buffer.length() && Character.isWhitespace(buffer.charAt(i))) {
            i++;
        }
        if (i >= buffer.length()) {
            return true; // noch unklar: lieber warten (der Rest folgt im nächsten Stück)
        }
        char c = buffer.charAt(i);
        if (Character.isLowerCase(c)) {
            return true;
        }
        int end = i;
        while (end < buffer.length() && end < i + 3 && Character.isLetter(buffer.charAt(end))) {
            end++;
        }
        String prefix = buffer.substring(i, end).toLowerCase(Locale.GERMAN);
        boolean wordComplete = end < buffer.length() || prefix.length() >= 3;
        for (String month : MONTHS) {
            // Ist das Wort noch nicht ganz da ("Ma"), reicht ein passender Anfang: lieber warten.
            if (wordComplete ? prefix.equals(month) || prefix.length() == 3 && month.startsWith(prefix)
                    : month.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static final Set<String> MONTHS =
            Set.of("jan", "feb", "mär", "apr", "mai", "jun", "jul", "aug", "sep", "okt", "nov", "dez");
}
