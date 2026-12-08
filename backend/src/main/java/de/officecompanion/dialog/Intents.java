package de.officecompanion.dialog;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Erkennt die festen Sprachbefehle und eindeutige Zustimmung (ohne LLM, damit es verlässlich ist). */
public final class Intents {

    public enum Intent {
        ENROLL,
        WHAT_DO_YOU_KNOW,
        FORGET_ME,
        CANCEL,
        NONE
    }

    private static final List<String> ENROLL = List.of(
            "lern mich kennen", "lerne mich kennen", "lern mich bitte kennen", "lerne mich bitte kennen",
            "merk dir mein gesicht", "merke dir mein gesicht", "speicher mich", "speichere mich");
    private static final List<String> WHAT_KNOW = List.of(
            "was weißt du über mich", "was weisst du über mich", "was weißt du von mir", "was hast du über mich gespeichert",
            "was speicherst du über mich", "welche daten hast du über mich", "was weißt du alles über mich");
    private static final List<String> FORGET = List.of(
            "vergiss mich", "vergiß mich", "lösch mich", "lösche mich", "lösch alles über mich", "lösche alles über mich",
            "lösche meine daten", "lösch meine daten");
    private static final Set<String> CANCEL = Set.of("abbrechen", "abbruch", "stopp", "stop", "halt", "vergiss es");

    /** Nur diese Antworten gelten als eindeutiges Ja – alles andere ist ein Nein. */
    private static final Set<String> CLEAR_YES = Set.of(
            "ja", "jawohl", "ja bitte", "ja gerne", "ja gern", "ja klar", "ja natürlich", "ja sicher", "ja genau",
            "einverstanden", "ja einverstanden", "ich bin einverstanden", "ja ich bin einverstanden",
            "ja das ist okay", "ja das ist ok");
    /** Für Rückfragen wie "Habe ich deinen Namen richtig verstanden?" (keine Einwilligung). */
    private static final Set<String> CONFIRM = Set.of(
            "ja das stimmt", "das stimmt", "stimmt", "ja richtig", "richtig", "genau", "ja genau", "korrekt");

    private static final Pattern PUNCT = Pattern.compile("[\\p{Punct}„“‚‘«»…]+");

    private Intents() {
    }

    static String normalize(String text) {
        return PUNCT.matcher(text.toLowerCase(Locale.GERMAN)).replaceAll(" ").replaceAll("\\s+", " ").strip();
    }

    public static Intent classify(String text) {
        String n = normalize(text);
        if (ENROLL.stream().anyMatch(n::contains)) {
            return Intent.ENROLL;
        }
        if (WHAT_KNOW.stream().anyMatch(n::contains)) {
            return Intent.WHAT_DO_YOU_KNOW;
        }
        if (FORGET.stream().anyMatch(p -> n.equals(p) || n.startsWith(p + " ") || n.endsWith(" " + p) || n.contains(" " + p + " "))) {
            return Intent.FORGET_ME;
        }
        if (CANCEL.contains(n)) {
            return Intent.CANCEL;
        }
        return Intent.NONE;
    }

    /** Eindeutiges Ja – "ja aber", "jein", "vielleicht" usw. zählen nicht. */
    public static boolean isClearYes(String text) {
        return CLEAR_YES.contains(normalize(text));
    }

    public static boolean isConfirmation(String text) {
        String n = normalize(text);
        return CLEAR_YES.contains(n) || CONFIRM.contains(n);
    }

    private static final Pattern NAME_PREFIX = Pattern.compile(
            "^(ich heiße|ich heisse|mein name ist|ich bin der|ich bin die|ich bin|man nennt mich|nenn mich|nenne mich|das ist|hier ist)\\s+",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ROLE_PREFIX = Pattern.compile(
            "^(ich bin hier( als| der| die)?|ich arbeite hier als|ich arbeite als|ich bin der|ich bin die|ich bin|meine rolle ist|"
                    + "ich mache|ich bin zuständig für|als)\\s+", Pattern.CASE_INSENSITIVE);

    /** Zieht einen Namen aus "Ich heiße Anna Schmidt." → "Anna Schmidt". */
    public static String extractName(String text) {
        String t = text.strip().replaceAll("[.!?…]+$", "").strip();
        t = NAME_PREFIX.matcher(t).replaceFirst("");
        t = t.replaceAll("(?i)\\s+(und du|und wer bist du)$", "");
        String[] words = t.split("\\s+");
        var sb = new StringBuilder();
        for (int i = 0; i < Math.min(words.length, 4); i++) {
            String w = words[i].replaceAll("[^\\p{L}\\-']", "");
            if (w.isEmpty()) {
                continue;
            }
            if (!sb.isEmpty()) {
                sb.append(' ');
            }
            sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return sb.toString();
    }

    /** "Ich arbeite hier als Entwicklerin." → "Entwicklerin". */
    public static String extractRole(String text) {
        String t = text.strip().replaceAll("[.!?…]+$", "").strip();
        t = ROLE_PREFIX.matcher(t).replaceFirst("");
        t = t.replaceAll("(?i)^(ein|eine|einer)\\s+", "");
        if (t.isEmpty()) {
            return "";
        }
        return Character.toUpperCase(t.charAt(0)) + t.substring(1);
    }
}
