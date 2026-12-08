package de.officecompanion.dialog;

import static org.assertj.core.api.Assertions.assertThat;

import de.officecompanion.dialog.Intents.Intent;
import org.junit.jupiter.api.Test;

class IntentsTest {

    @Test
    void recognizesCommands() {
        assertThat(Intents.classify("Hey Companion, get to know me!")).isEqualTo(Intent.ENROLL);
        assertThat(Intents.classify("Please remember my face.")).isEqualTo(Intent.ENROLL);
        assertThat(Intents.classify("What do you know about me?")).isEqualTo(Intent.WHAT_DO_YOU_KNOW);
        assertThat(Intents.classify("Forget me.")).isEqualTo(Intent.FORGET_ME);
        assertThat(Intents.classify("Please delete my data")).isEqualTo(Intent.FORGET_ME);
        assertThat(Intents.classify("Cancel!")).isEqualTo(Intent.CANCEL);
        assertThat(Intents.classify("What's the weather like?")).isEqualTo(Intent.NONE);
    }

    @Test
    void onlyClearYesCountsAsConsent() {
        assertThat(Intents.isClearYes("Yes.")).isTrue();
        assertThat(Intents.isClearYes("Yes, I agree!")).isTrue();
        assertThat(Intents.isClearYes("I agree")).isTrue();
        assertThat(Intents.isClearYes("Yes, but only briefly")).isFalse();
        assertThat(Intents.isClearYes("maybe")).isFalse();
        assertThat(Intents.isClearYes("No")).isFalse();
        assertThat(Intents.isClearYes("Correct")).isFalse(); // nur für Rückfragen, nicht als Einwilligung
        assertThat(Intents.isConfirmation("That's right")).isTrue();
    }

    @Test
    void extractsNameAndRole() {
        assertThat(Intents.extractName("My name is anna smith.")).isEqualTo("Anna Smith");
        assertThat(Intents.extractName("I'm Jürgen")).isEqualTo("Jürgen");
        assertThat(Intents.extractName("Tom")).isEqualTo("Tom");
        assertThat(Intents.extractRole("I work here as a developer.")).isEqualTo("Developer");
        assertThat(Intents.extractRole("I'm the head of sales")).isEqualTo("Head of sales");
        assertThat(Intents.extractRole("Project manager")).isEqualTo("Project manager");
    }
}