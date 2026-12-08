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
        assertThat(split("Hello Anna! How are you? I'm fine.", 3))
                .containsExactly("Hello Anna!", "How are you?", "I'm fine.");
    }

    @Test
    void keepsAbbreviationsTogether() {
        for (int chunk = 1; chunk <= 6; chunk++) {
            assertThat(split("Ask Dr. Miller, e.g. tomorrow at 9 a.m. today. Then take a break.", chunk))
                    .as("chunk %d", chunk)
                    .containsExactly("Ask Dr. Miller, e.g. tomorrow at 9 a.m. today.", "Then take a break.");
        }
    }

    @Test
    void numberAtSentenceEndSplits() {
        assertThat(split("The answer is 42. Any questions?", 5))
                .containsExactly("The answer is 42.", "Any questions?");
    }

    @Test
    void singleLetterWordAtSentenceEndSplits() {
        assertThat(split("Nobody knows it better than I. Then again, who knows?", 4))
                .containsExactly("Nobody knows it better than I.", "Then again, who knows?");
    }

    @Test
    void decimalNumbersStayIntact() {
        assertThat(split("It is 3.5 degrees. Cold.", 1)).containsExactly("It is 3.5 degrees.", "Cold.");
    }

    @Test
    void longFirstSentenceIsCutAtComma() {
        String first = "This is a rather long first sentence with very many words in it, which simply does not stop";
        List<String> parts = split(first + ", until it finally ends. Second sentence, short, with commas.", 4);
        // erst nach mindestens 50 Zeichen wird am Komma geteilt
        assertThat(parts.get(0)).endsWith("words in it,");
        assertThat(parts).last().isEqualTo("Second sentence, short, with commas.");
    }

    @Test
    void shortFirstSentenceIsNotCutAtComma() {
        assertThat(split("Yes, sure. What do you need?", 3)).containsExactly("Yes, sure.", "What do you need?");
    }

    @Test
    void flushReturnsRestWithoutPunctuation() {
        assertThat(split("A sentence without a period", 3)).containsExactly("A sentence without a period");
    }

    @Test
    void ignoresFragmentsWithoutLetters() {
        assertThat(split("Good. … ", 2)).containsExactly("Good.");
    }
}