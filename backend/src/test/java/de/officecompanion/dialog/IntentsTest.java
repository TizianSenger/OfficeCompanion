package de.officecompanion.dialog;

import static org.assertj.core.api.Assertions.assertThat;

import de.officecompanion.dialog.Intents.Intent;
import org.junit.jupiter.api.Test;

class IntentsTest {

    @Test
    void recognizesCommands() {
        assertThat(Intents.classify("Hey Companion, lern mich kennen!")).isEqualTo(Intent.ENROLL);
        assertThat(Intents.classify("Was weißt du über mich?")).isEqualTo(Intent.WHAT_DO_YOU_KNOW);
        assertThat(Intents.classify("Vergiss mich.")).isEqualTo(Intent.FORGET_ME);
        assertThat(Intents.classify("Bitte lösche meine Daten")).isEqualTo(Intent.FORGET_ME);
        assertThat(Intents.classify("Abbrechen!")).isEqualTo(Intent.CANCEL);
        assertThat(Intents.classify("Wie wird das Wetter?")).isEqualTo(Intent.NONE);
        assertThat(Intents.classify("Vergiss mich nicht zu erinnern")).isEqualTo(Intent.FORGET_ME); // bewusst streng: Rückfrage folgt
    }

    @Test
    void onlyClearYesCountsAsConsent() {
        assertThat(Intents.isClearYes("Ja.")).isTrue();
        assertThat(Intents.isClearYes("Ja, ich bin einverstanden!")).isTrue();
        assertThat(Intents.isClearYes("einverstanden")).isTrue();
        assertThat(Intents.isClearYes("Ja, aber nur kurz")).isFalse();
        assertThat(Intents.isClearYes("Jein")).isFalse();
        assertThat(Intents.isClearYes("vielleicht")).isFalse();
        assertThat(Intents.isClearYes("Nein")).isFalse();
        assertThat(Intents.isClearYes("Genau")).isFalse(); // nur für Rückfragen, nicht als Einwilligung
        assertThat(Intents.isConfirmation("Genau")).isTrue();
    }

    @Test
    void extractsNameAndRole() {
        assertThat(Intents.extractName("Ich heiße anna schmidt.")).isEqualTo("Anna Schmidt");
        assertThat(Intents.extractName("Mein Name ist Jürgen")).isEqualTo("Jürgen");
        assertThat(Intents.extractName("Tom")).isEqualTo("Tom");
        assertThat(Intents.extractRole("Ich arbeite hier als Entwicklerin.")).isEqualTo("Entwicklerin");
        assertThat(Intents.extractRole("ich bin die Teamleiterin vom Vertrieb")).isEqualTo("Teamleiterin vom Vertrieb");
        assertThat(Intents.extractRole("Projektmanager")).isEqualTo("Projektmanager");
    }
}
