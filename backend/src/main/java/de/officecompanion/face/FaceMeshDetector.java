package de.officecompanion.face;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import java.nio.FloatBuffer;
import java.util.Map;

/**
 * Gesichtsnetz mit 478 Punkten (Google MediaPipe Face Mesh V2, als ONNX): das ganze Gesicht von der
 * Stirn bis zum Kinn, Augen, Iris, Brauen, Nase, Lippen. Nur für die Anzeige; wird nirgends gespeichert.
 *
 * <p>Wie in MediaPipe wird ein quadratischer Ausschnitt (1,5 × größere Boxseite) um die Gesichtsmitte
 * genommen und so gedreht, dass die Augen waagerecht liegen; das Modell bekommt ihn als 256×256 RGB
 * (0..1, NHWC). Die Punkte kommen in Ausschnitt-Pixeln zurück und werden zurück ins Bild gerechnet.
 */
public final class FaceMeshDetector implements AutoCloseable {

    public static final int POINTS = 478;
    private static final int SIZE = 256;
    /** Unterhalb dieser Wahrscheinlichkeit ist im Ausschnitt kein Gesicht – dann kein Netz. */
    private static final float MIN_PRESENCE = 0.5f;

    private final OrtEnvironment env;
    private final OrtSession session;
    private final String inputName;

    public FaceMeshDetector(OrtEnvironment env, OrtSession session) {
        this.env = env;
        this.session = session;
        this.inputName = session.getInputNames().iterator().next();
    }

    /**
     * @param box       Gesichtsbox x1, y1, x2, y2
     * @param landmarks 5 Detektorpunkte (Augen zuerst) für die Drehung; null = nicht drehen
     * @return 478 Punkte als x0, y0, x1, y1 … in Bildkoordinaten, oder null, wenn kein Gesicht erkannt wurde
     */
    public float[] detect(RgbImage image, float[] box, float[] landmarks) throws OrtException {
        float cx = (box[0] + box[2]) / 2f;
        float cy = (box[1] + box[3]) / 2f;
        float side = Math.max(box[2] - box[0], box[3] - box[1]) * 1.5f;
        float step = side / SIZE;
        double angle = landmarks != null && landmarks.length >= 4
                ? Math.atan2(landmarks[3] - landmarks[1], landmarks[2] - landmarks[0]) : 0;
        float cos = (float) Math.cos(angle);
        float sin = (float) Math.sin(angle);

        float[] input = new float[SIZE * SIZE * 3];
        int i = 0;
        for (int v = 0; v < SIZE; v++) {
            float dy = (v + 0.5f - SIZE / 2f) * step;
            for (int u = 0; u < SIZE; u++) {
                float dx = (u + 0.5f - SIZE / 2f) * step;
                float x = cx + dx * cos - dy * sin;
                float y = cy + dx * sin + dy * cos;
                input[i++] = image.sample(x, y, 16) / 255f;
                input[i++] = image.sample(x, y, 8) / 255f;
                input[i++] = image.sample(x, y, 0) / 255f;
            }
        }
        float[] raw;
        float presence;
        try (OnnxTensor tensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(input), new long[] {1, SIZE, SIZE, 3});
             OrtSession.Result result = session.run(Map.of(inputName, tensor))) {
            raw = ((float[][][][]) result.get(0).getValue())[0][0][0];
            float logit = ((float[][][][]) result.get(1).getValue())[0][0][0][0];
            presence = (float) (1 / (1 + Math.exp(-logit)));
        }
        if (presence < MIN_PRESENCE) {
            return null;
        }
        float[] out = new float[POINTS * 2];
        for (int p = 0; p < POINTS; p++) {
            float dx = (raw[3 * p] - SIZE / 2f) * step;
            float dy = (raw[3 * p + 1] - SIZE / 2f) * step;
            out[2 * p] = cx + dx * cos - dy * sin;
            out[2 * p + 1] = cy + dx * sin + dy * cos;
        }
        return out;
    }

    @Override
    public void close() throws OrtException {
        session.close();
    }
}
