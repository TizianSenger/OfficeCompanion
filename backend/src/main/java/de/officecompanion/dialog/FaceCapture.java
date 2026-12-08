package de.officecompanion.dialog;

import java.util.function.Consumer;

/** Aufnahme von Gesichtsvektoren beim Kennenlernen (von der Bildauswertung bereitgestellt). */
public interface FaceCapture {

    /** Ab jetzt für jedes Bild mit genau einem Gesicht dessen Vektor liefern. */
    void startCapture(Consumer<float[]> sink);

    void stopCapture();

    /** Gesichter neu abgleichen (nach dem Kennenlernen oder Löschen). */
    void refreshIdentities();

    /** Ist gerade genau ein Gesicht zu sehen? */
    boolean singleFaceVisible();

    FaceCapture NONE = new FaceCapture() {
        public void startCapture(Consumer<float[]> sink) {
        }

        public void stopCapture() {
        }

        public void refreshIdentities() {
        }

        public boolean singleFaceVisible() {
            return false;
        }
    };
}
