package de.officecompanion.tts;

import java.util.regex.Pattern;

/** Bereitet LLM-Text zum Vorlesen auf: Markdown, Links und Emojis entfernen. */
public final class SpeakableText {

    private static final Pattern URL = Pattern.compile("https?://\\S+");
    private static final Pattern MARKDOWN = Pattern.compile("[*_`#>|~]+");
    private static final Pattern LIST_MARKER = Pattern.compile("(?m)^\\s*(?:[-•]|\\d+[.)])\\s+");
    private static final Pattern EMOJI = Pattern.compile("[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{FE0F}\\x{200D}]");

    private SpeakableText() {
    }

    public static String of(String text) {
        String s = URL.matcher(text).replaceAll("");
        s = LIST_MARKER.matcher(s).replaceAll("");
        s = MARKDOWN.matcher(s).replaceAll("");
        s = EMOJI.matcher(s).replaceAll("");
        return s.replaceAll("\\s+", " ").strip();
    }
}
