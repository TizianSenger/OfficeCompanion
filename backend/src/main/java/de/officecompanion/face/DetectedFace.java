package de.officecompanion.face;

/**
 * Ein gefundenes Gesicht in Bildkoordinaten (Pixel).
 *
 * @param box       x1, y1, x2, y2
 * @param score     Sicherheit des Detektors (0..1)
 * @param landmarks 5 Punkte (Augen, Nase, Mundwinkel) als x0, y0, x1, y1, …
 */
public record DetectedFace(float[] box, float score, float[] landmarks) {

    public float width() {
        return box[2] - box[0];
    }

    public float height() {
        return box[3] - box[1];
    }

    public float area() {
        return Math.max(0, width()) * Math.max(0, height());
    }
}
