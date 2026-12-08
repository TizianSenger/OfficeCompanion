package de.officecompanion.dialog;

/**
 * Hinweistext für die Einwilligung. Bei jeder inhaltlichen Änderung {@link #VERSION} erhöhen – die
 * Version wird mit jeder Einwilligung gespeichert.
 */
public final class ConsentNotice {

    public static final String VERSION = "1";

    public static final String TEXT = """
            Wenn du einverstanden bist, speichere ich verschlüsselt auf diesem Rechner: \
            Merkmale deines Gesichts als Zahlenvektor – keine Fotos –, deinen Namen, deine Rolle \
            und Notizen aus unseren Gesprächen. Nichts davon verlässt diesen Rechner. \
            Du kannst jederzeit fragen, was ich über dich weiß, und mit "Vergiss mich" alles löschen.""";

    public static final String QUESTION = "Bist du damit einverstanden? Bitte antworte mit Ja oder Nein.";

    private ConsentNotice() {
    }
}
