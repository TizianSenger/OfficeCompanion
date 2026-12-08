package de.officecompanion.speech;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TranscriptFilterTest {

    @Test
    void keepsNormalSpeech() {
        assertThat(TranscriptFilter.clean(" Guten Morgen, wie geht's?\n")).isEqualTo("Guten Morgen, wie geht's?");
    }

    @Test
    void dropsTypicalHallucinations() {
        assertThat(TranscriptFilter.clean("Untertitel im Auftrag des ZDF, 2021")).isEmpty();
        assertThat(TranscriptFilter.clean("Vielen Dank fürs Zuschauen!")).isEmpty();
        assertThat(TranscriptFilter.clean("[Musik]")).isEmpty();
        assertThat(TranscriptFilter.clean("(Applaus) *Lachen*")).isEmpty();
        assertThat(TranscriptFilter.clean(" ... ")).isEmpty();
    }

    @Test
    void keepsSentencesThatOnlyStartLikeShortPhrases() {
        assertThat(TranscriptFilter.clean("Musik hören wir später.")).isEqualTo("Musik hören wir später.");
        assertThat(TranscriptFilter.clean("Bis zum nächsten Mal!")).isEqualTo("Bis zum nächsten Mal!");
    }

    @Test
    void removesBracketedNoiseInsideSpeech() {
        assertThat(TranscriptFilter.clean("[Musik] Hallo zusammen")).isEqualTo("Hallo zusammen");
    }
}
