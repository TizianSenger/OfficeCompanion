package de.officecompanion.dialog;

/**
 * Hinweistext für die Einwilligung. Bei jeder inhaltlichen Änderung {@link #VERSION} erhöhen – die
 * Version wird mit jeder Einwilligung gespeichert.
 */
public final class ConsentNotice {

    public static final String VERSION = "2-en";

    public static final String TEXT = """
            If you agree, I will store the following, encrypted, on this computer: \
            features of your face as a vector of numbers – no photos –, your name, your role \
            and notes from our conversations. None of it ever leaves this computer. \
            You can ask me at any time what I know about you, and say "Forget me" to delete everything.""";

    public static final String QUESTION = "Do you agree? Please answer yes or no.";

    private ConsentNotice() {
    }
}
