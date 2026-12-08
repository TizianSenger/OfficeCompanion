package de.officecompanion.dialog;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Erkennt die festen Sprachbefehle und eindeutige Zustimmung (ohne LLM, damit es verlässlich ist). Englisch. */
public final class Intents {

    public enum Intent {
        ENROLL,
        WHAT_DO_YOU_KNOW,
        FORGET_ME,
        CANCEL,
        NONE
    }

    private static final List<String> ENROLL = List.of(
            "get to know me", "learn who i am", "learn my face", "remember my face", "remember me", "save my face",
            "please get to know me");
    private static final List<String> WHAT_KNOW = List.of(
            "what do you know about me", "what have you stored about me", "what have you saved about me",
            "what data do you have about me", "what do you remember about me", "what did you store about me");
    private static final List<String> FORGET = List.of(
            "forget me", "delete me", "delete everything about me", "delete my data", "erase my data",
            "forget everything about me");
    private static final Set<String> CANCEL = Set.of("cancel", "stop", "abort", "never mind", "nevermind", "forget it");

    /** Nur diese Antworten gelten als eindeutiges Ja – alles andere ist ein Nein. */
    private static final Set<String> CLEAR_YES = Set.of(
            "yes", "yes please", "yes i do", "yes i agree", "i agree", "i do", "agreed", "yes agreed", "yes of course",
            "yes sure", "yes that's fine", "yes that is fine", "yes that's okay", "yes that is okay", "yeah", "yep");
    /** Für Rückfragen wie "Did I get your name right?" (keine Einwilligung). */
    private static final Set<String> CONFIRM = Set.of(
            "correct", "that's correct", "that is correct", "that's right", "that is right", "right", "exactly",
            "yes correct", "yes that's right", "yes that's correct", "yes exactly", "sure", "ok", "okay");

    private static final Pattern PUNCT = Pattern.compile("[\\p{Punct}&&[^']]+|[“”‘’«»…]+");

    private Intents() {
    }

    static String normalize(String text) {
        return PUNCT.matcher(text.toLowerCase(Locale.ENGLISH).replace('’', '\'')).replaceAll(" ").replaceAll("\\s+", " ").strip();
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

    /** Eindeutiges Ja – "yes but", "maybe" usw. zählen nicht. */
    public static boolean isClearYes(String text) {
        return CLEAR_YES.contains(normalize(text));
    }

    public static boolean isConfirmation(String text) {
        String n = normalize(text);
        return CLEAR_YES.contains(n) || CONFIRM.contains(n);
    }

    private static final Pattern NAME_PREFIX = Pattern.compile(
            "^(my name is|my name's|i am|i'm|im|call me|it's|it is|this is|they call me|you can call me)\\s+",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ROLE_PREFIX = Pattern.compile(
            "^(i work here as|i work as|i'm working as|my role is|my job is|i'm the|i am the|i'm an|i am an|i'm a|i am a|"
                    + "i'm|i am|i do|i'm responsible for|as)\\s+", Pattern.CASE_INSENSITIVE);

    /** "My name is anna smith." → "Anna Smith". */
    public static String extractName(String text) {
        String t = text.strip().replaceAll("[.!?…]+$", "").strip();
        t = NAME_PREFIX.matcher(t).replaceFirst("");
        t = t.replaceAll("(?i)\\s+(and you|and who are you|nice to meet you)$", "");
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

    /** "I work here as a developer." → "Developer". */
    public static String extractRole(String text) {
        String t = text.strip().replaceAll("[.!?…]+$", "").strip();
        t = ROLE_PREFIX.matcher(t).replaceFirst("");
        t = t.replaceAll("(?i)^(a|an|the)\\s+", "");
        if (t.isEmpty()) {
            return "";
        }
        return Character.toUpperCase(t.charAt(0)) + t.substring(1);
    }
}
