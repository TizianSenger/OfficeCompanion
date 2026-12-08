package de.officecompanion.face;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Gesichtsdetektor SCRFD (InsightFace, z. B. det_10g.onnx).
 *
 * <p>Das Bild wird unter Beibehaltung des Seitenverhältnisses in ein quadratisches Eingabebild
 * (Standard 640×640) eingepasst. Ausgaben je Stufe (Stride 8/16/32): Scores, Abstände zur Box und
 * 5 Landmarken – in dieser Reihenfolge, wie in der InsightFace-Referenzimplementierung.
 */
public final class ScrfdDetector implements AutoCloseable {

    private static final int[] STRIDES = {8, 16, 32};
    private static final int ANCHORS_PER_CELL = 2;

    private final OrtEnvironment env;
    private final OrtSession session;
    private final String inputName;
    private final int size;
    private final float scoreThreshold;
    private final float nmsThreshold = 0.4f;

    public ScrfdDetector(OrtEnvironment env, OrtSession session, int size, float scoreThreshold) {
        this.env = env;
        this.session = session;
        this.inputName = session.getInputNames().iterator().next();
        this.size = size;
        this.scoreThreshold = scoreThreshold;
    }

    public List<DetectedFace> detect(RgbImage image) throws OrtException {
        // 1. Einpassen (oben links, Rest schwarz) und normalisieren: (x - 127.5) / 128, RGB, NCHW
        float scale = Math.min((float) size / image.width(), (float) size / image.height());
        int newW = Math.round(image.width() * scale);
        int newH = Math.round(image.height() * scale);
        int plane = size * size;
        float[] input = new float[3 * plane];
        float empty = -127.5f / 128f;
        java.util.Arrays.fill(input, empty);
        float inv = 1f / scale;
        for (int y = 0; y < newH; y++) {
            float sy = (y + 0.5f) * inv - 0.5f;
            for (int x = 0; x < newW; x++) {
                float sx = (x + 0.5f) * inv - 0.5f;
                int i = y * size + x;
                input[i] = (image.sample(sx, sy, 16) - 127.5f) / 128f;
                input[plane + i] = (image.sample(sx, sy, 8) - 127.5f) / 128f;
                input[2 * plane + i] = (image.sample(sx, sy, 0) - 127.5f) / 128f;
            }
        }

        // 2. Netz ausführen
        List<DetectedFace> candidates = new ArrayList<>();
        try (OnnxTensor tensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(input), new long[] {1, 3, size, size});
             OrtSession.Result result = session.run(Map.of(inputName, tensor))) {
            int levels = STRIDES.length;
            for (int level = 0; level < levels; level++) {
                int stride = STRIDES[level];
                float[] scores = flatten(result.get(level).getValue());
                float[] boxes = flatten(result.get(level + levels).getValue());
                float[] kps = flatten(result.get(level + 2 * levels).getValue());
                int cells = size / stride;
                for (int idx = 0; idx < scores.length; idx++) {
                    float score = scores[idx];
                    if (score < scoreThreshold) {
                        continue;
                    }
                    int cell = idx / ANCHORS_PER_CELL;
                    float cx = (cell % cells) * stride;
                    float cy = (float) (cell / cells) * stride;
                    float[] box = {
                            (cx - boxes[idx * 4] * stride) * inv,
                            (cy - boxes[idx * 4 + 1] * stride) * inv,
                            (cx + boxes[idx * 4 + 2] * stride) * inv,
                            (cy + boxes[idx * 4 + 3] * stride) * inv};
                    float[] landmarks = new float[10];
                    for (int k = 0; k < 5; k++) {
                        landmarks[2 * k] = (cx + kps[idx * 10 + 2 * k] * stride) * inv;
                        landmarks[2 * k + 1] = (cy + kps[idx * 10 + 2 * k + 1] * stride) * inv;
                    }
                    candidates.add(new DetectedFace(box, score, landmarks));
                }
            }
        }
        return nms(candidates);
    }

    /** Ausgaben haben je nach Export die Form [N, k] oder [1, N, k] – hier flach. */
    private static float[] flatten(Object value) {
        if (value instanceof float[][][] a) {
            return flatten(a[0]);
        }
        if (value instanceof float[][] a) {
            int cols = a.length == 0 ? 0 : a[0].length;
            float[] out = new float[a.length * cols];
            for (int i = 0; i < a.length; i++) {
                System.arraycopy(a[i], 0, out, i * cols, cols);
            }
            return out;
        }
        if (value instanceof float[] a) {
            return a;
        }
        throw new IllegalStateException("Unerwartete SCRFD-Ausgabe: " + value.getClass());
    }

    private List<DetectedFace> nms(List<DetectedFace> faces) {
        faces.sort(Comparator.comparingDouble(DetectedFace::score).reversed());
        List<DetectedFace> kept = new ArrayList<>();
        for (DetectedFace f : faces) {
            boolean overlaps = false;
            for (DetectedFace k : kept) {
                if (iou(f.box(), k.box()) > nmsThreshold) {
                    overlaps = true;
                    break;
                }
            }
            if (!overlaps) {
                kept.add(f);
            }
        }
        return kept;
    }

    static float iou(float[] a, float[] b) {
        float ix = Math.max(0, Math.min(a[2], b[2]) - Math.max(a[0], b[0]));
        float iy = Math.max(0, Math.min(a[3], b[3]) - Math.max(a[1], b[1]));
        float inter = ix * iy;
        float union = (a[2] - a[0]) * (a[3] - a[1]) + (b[2] - b[0]) * (b[3] - b[1]) - inter;
        return union <= 0 ? 0 : inter / union;
    }

    @Override
    public void close() throws OrtException {
        session.close();
    }
}
