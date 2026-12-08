package de.officecompanion.face;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import java.nio.FloatBuffer;
import java.util.Map;

/**
 * Gesichtsmerkmale mit ArcFace (InsightFace, z. B. w600k_r50.onnx): Das Gesicht wird anhand der
 * 5 Landmarken auf 112×112 ausgerichtet; heraus kommt ein normierter Vektor (512 Zahlen).
 *
 * <p>Datenschutz: Der Vektor ist kein Bild und lässt sich nicht in ein Foto zurückverwandeln. Für Gäste
 * wird er nur für den Vergleich verwendet und sofort verworfen.
 */
public final class ArcFaceEmbedder implements AutoCloseable {

    /** Ziel-Landmarken der ArcFace-Ausrichtung (112×112). */
    private static final float[] TEMPLATE = {
            38.2946f, 51.6963f, 73.5318f, 51.5014f, 56.0252f, 71.7366f, 41.5493f, 92.3655f, 70.7299f, 92.2041f};
    private static final int SIZE = 112;

    private final OrtEnvironment env;
    private final OrtSession session;
    private final String inputName;

    public ArcFaceEmbedder(OrtEnvironment env, OrtSession session) {
        this.env = env;
        this.session = session;
        this.inputName = session.getInputNames().iterator().next();
    }

    public float[] embed(RgbImage image, float[] landmarks) throws OrtException {
        float[] input = align(image, landmarks);
        try (OnnxTensor tensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(input), new long[] {1, 3, SIZE, SIZE});
             OrtSession.Result result = session.run(Map.of(inputName, tensor))) {
            float[] raw = ((float[][]) result.get(0).getValue())[0];
            return normalize(raw);
        }
    }

    /** Ähnlichkeitstransformation Landmarken → Vorlage, dann bilineares Abtasten; (x - 127.5) / 127.5, RGB. */
    static float[] align(RgbImage image, float[] landmarks) {
        float[] m = similarity(landmarks, TEMPLATE); // dst = [a -b tx; b a ty] * src
        float a = m[0];
        float b = m[1];
        float tx = m[2];
        float ty = m[3];
        float s2 = a * a + b * b;
        int plane = SIZE * SIZE;
        float[] out = new float[3 * plane];
        for (int v = 0; v < SIZE; v++) {
            for (int u = 0; u < SIZE; u++) {
                float du = u - tx;
                float dv = v - ty;
                float x = (a * du + b * dv) / s2;
                float y = (-b * du + a * dv) / s2;
                int i = v * SIZE + u;
                out[i] = (image.sample(x, y, 16) - 127.5f) / 127.5f;
                out[plane + i] = (image.sample(x, y, 8) - 127.5f) / 127.5f;
                out[2 * plane + i] = (image.sample(x, y, 0) - 127.5f) / 127.5f;
            }
        }
        return out;
    }

    /**
     * Kleinste-Quadrate-Ähnlichkeitstransformation (Drehung, Skalierung, Verschiebung) von src nach dst.
     *
     * @return a, b, tx, ty mit dst = [a -b; b a] * src + t
     */
    static float[] similarity(float[] src, float[] dst) {
        int n = src.length / 2;
        double mx = 0, my = 0, mu = 0, mv = 0;
        for (int i = 0; i < n; i++) {
            mx += src[2 * i];
            my += src[2 * i + 1];
            mu += dst[2 * i];
            mv += dst[2 * i + 1];
        }
        mx /= n;
        my /= n;
        mu /= n;
        mv /= n;
        double num1 = 0, num2 = 0, den = 0;
        for (int i = 0; i < n; i++) {
            double x = src[2 * i] - mx;
            double y = src[2 * i + 1] - my;
            double u = dst[2 * i] - mu;
            double v = dst[2 * i + 1] - mv;
            num1 += x * u + y * v;
            num2 += x * v - y * u;
            den += x * x + y * y;
        }
        double a = num1 / den;
        double b = num2 / den;
        double tx = mu - (a * mx - b * my);
        double ty = mv - (b * mx + a * my);
        return new float[] {(float) a, (float) b, (float) tx, (float) ty};
    }

    public static float[] normalize(float[] v) {
        double sum = 0;
        for (float x : v) {
            sum += x * x;
        }
        float norm = (float) Math.sqrt(sum);
        float[] out = new float[v.length];
        for (int i = 0; i < v.length; i++) {
            out[i] = v[i] / norm;
        }
        return out;
    }

    /** Kosinus-Ähnlichkeit zweier normierter Vektoren. */
    public static float cosine(float[] a, float[] b) {
        float dot = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
        }
        return dot;
    }

    @Override
    public void close() throws OrtException {
        session.close();
    }
}
