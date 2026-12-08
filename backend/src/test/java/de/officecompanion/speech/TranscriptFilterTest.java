package de.officecompanion.speech;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TranscriptFilterTest {

    @Test
    void keepsNormalSpeech() {
        assertThat(TranscriptFilter.clean(" Good morning, how are you?\n")).isEqualTo("Good morning, how are you?");
    }

    @Test
    void dropsTypicalHallucinations() {
        assertThat(TranscriptFilter.clean("Thanks for watching!")).isEmpty();
        assertThat(TranscriptFilter.clean("Thank you for watching.")).isEmpty();
        assertThat(TranscriptFilter.clean("[Music]")).isEmpty();
        assertThat(TranscriptFilter.clean("(applause) *laughs*")).isEmpty();
        assertThat(TranscriptFilter.clean(" ... ")).isEmpty();
        assertThat(TranscriptFilter.clean("you")).isEmpty();
    }

    @Test
    void keepsSentencesThatOnlyStartLikeShortPhrases() {
        assertThat(TranscriptFilter.clean("Music is my hobby.")).isEqualTo("Music is my hobby.");
        assertThat(TranscriptFilter.clean("You are great!")).isEqualTo("You are great!");
    }

    @Test
    void removesBracketedNoiseInsideSpeech() {
        assertThat(TranscriptFilter.clean("[Music] Hello everyone")).isEqualTo("Hello everyone");
    }
}