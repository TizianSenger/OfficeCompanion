package de.officecompanion.face;

import de.officecompanion.dialog.FaceCapture;

/**
 * Bildauswertung einer Verbindung: echte Kamera ({@link VisionSession}) oder im Demo-Modus eine
 * simulierte Person ({@code de.officecompanion.demo.DemoVision}).
 */
public interface Vision extends FaceCapture, AutoCloseable {

    /** Ein Kamerabild (JPEG) vom Frontend. */
    void onFrame(byte[] jpeg);

    /** Kamera im Frontend an/aus. */
    void onCamera(boolean on);

    @Override
    void close();
}
