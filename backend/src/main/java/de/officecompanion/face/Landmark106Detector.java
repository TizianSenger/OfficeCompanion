package de.officecompanion.face;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import java.nio.FloatBuffer;
import java.util.Map;

/**
 * 106 Gesichtspunkte (InsightFace 2d106det.onnx): Kinnlinie, Augenbrauen, Augen, Nase, Lippen.
 * Nur für die Anzeige (Gesichtsnetz im Kamerabild); wird nirgends gespeichert.
 *
 * <p>Eingabe: ein quadratischer Ausschnitt (1,5 × größere Boxseite) um die Gesichtsmitte, auf 192×192
 * skaliert, RGB mit Rohwerten 0..255. Ausgabe: 106 Punkte in [-1, 1] relativ zum Ausschnitt.
 */
public final class Landmark106Detector implements AutoCloseable {

    public static final int POINTS = 106;
    private static final int SIZE = 192;

    private final OrtEnvironment env;
    private final OrtSession session;
    private final String inputName;

    public Landmark106Detector(OrtEnvironment env, OrtSession session) {
        this.env = env;
        this.session = session;
        this.inputName = session.getInputNames().iterator().next();
    }

    /** @return 106 Punkte als x0, y0, x1, y1 … in Bildkoordinaten */
    public float[] detect(RgbImage image, float[] box) throws OrtException {
        float cx = (box[0] + box[2]) / 2f;
        float cy = (box[1] + box[3]) / 2f;
        float side = Math.max(box[2] - box[0], box[3] - box[1]) * 1.5f;
        float step = side / SIZE;
        int plane = SIZE * SIZE;
        float[] input = new float[3 * plane];
        // wie cv2.warpAffine in der InsightFace-Referenz: Ausgabepixel u ↦ cx + (u − 96) · step
        for (int v = 0; v < SIZE; v++) {
            float y = cy + (v - SIZE / 2f) * step;
            for (int u = 0; u < SIZE; u++) {
                float x = cx + (u - SIZE / 2f) * step;
                int i = v * SIZE + u;
                input[i] = image.sample(x, y, 16);
                input[plane + i] = image.sample(x, y, 8);
                input[2 * plane + i] = image.sample(x, y, 0);
            }
        }
        float[] raw;
        try (OnnxTensor tensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(input), new long[] {1, 3, SIZE, SIZE});
             OrtSession.Result result = session.run(Map.of(inputName, tensor))) {
            raw = ((float[][]) result.get(0).getValue())[0];
        }
        float half = side / 2f;
        float[] out = new float[POINTS * 2];
        for (int i = 0; i < POINTS; i++) {
            out[2 * i] = cx + raw[2 * i] * half;
            out[2 * i + 1] = cy + raw[2 * i + 1] * half;
        }
        return out;
    }

    @Override
    public void close() throws OrtException {
        session.close();
    }
}
