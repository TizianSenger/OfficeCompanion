package de.officecompanion.llm;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class SentenceSplitterTest {

    /** Gibt den Text in kleinen Stücken hinein, wie ein LLM-Stream. */
    private static List<String> split(String text, int chunk) {
        var splitter = new SentenceSplitter();
        var out = new ArrayList<String>();
        for (int i = 0; i < text.length(); i += chunk) {
            out.addAll(splitter.add(text.substring(i, Math.min(text.length(), i + chunk))));
        }
        out.addAll(splitter.flush());
        return out;
    }

    @Test
    void splitsAtSentenceEnds() {
        assertThat(split("Hallo Anna! Wie geht es dir? Mir geht es gut.", 3))
                .containsExactly("Hallo Anna!", "Wie geht es dir?", "Mir geht es gut.");
    }

    @Test
    void keepsAbbreviationsTogether() {
        assertThat(split("Das geht z. B. mit Dr. Müller. Danach Pause.", 2))
                .containsExactly("Das geht z. B. mit Dr. Müller.", "Danach Pause.");
    }

    @Test
    void ordinalBeforeMonthIsNoSentenceEnd() {
        assertThat(split("Das Treffen ist am 3. Mai. Bitte pünktlich.", 4))
                .containsExactly("Das Treffen ist am 3. Mai.", "Bitte pünktlich.");
    }

    @Test
    void ordinalSurvivesEveryChunkSize() {
        for (int chunk = 1; chunk <= 8; chunk++) {
            assertThat(split("Wir sehen uns am 12. Dezember. Bis dann.", chunk)).as("Stückgröße %d", chunk)
                    .containsExactly("Wir sehen uns am 12. Dezember.", "Bis dann.");
        }
    }

    @Test
    void numberAtSentenceEndSplits() {
        assertThat(split("Die Antwort ist 42. Noch Fragen?", 5))
                .containsExactly("Die Antwort ist 42.", "Noch Fragen?");
    }

    @Test
    void decimalNumbersStayIntact() {
        assertThat(split("Es sind 3.5 Grad. Kalt.", 1)).containsExactly("Es sind 3.5 Grad.", "Kalt.");
    }

    @Test
    void longFirstSentenceIsCutAtComma() {
        String first = "Das ist ein ziemlich langer erster Satz mit sehr vielen Wörtern, der einfach nicht aufhört";
        List<String> parts = split(first + ", bis er irgendwann endet. Zweiter Satz, kurz, mit Kommas.", 4);
        // erst nach mindestens 50 Zeichen wird am Komma geteilt
        assertThat(parts.get(0)).endsWith("Wörtern,");
        assertThat(parts).last().isEqualTo("Zweiter Satz, kurz, mit Kommas.");
    }

    @Test
    void shortFirstSentenceIsNotCutAtComma() {
        assertThat(split("Ja, gerne. Was brauchst du?", 3)).containsExactly("Ja, gerne.", "Was brauchst du?");
    }

    @Test
    void flushReturnsRestWithoutPunctuation() {
        assertThat(split("Ein Satz ohne Punkt", 3)).containsExactly("Ein Satz ohne Punkt");
    }

    @Test
    void ignoresFragmentsWithoutLetters() {
        assertThat(split("Gut. … ", 2)).containsExactly("Gut.");
    }
}
