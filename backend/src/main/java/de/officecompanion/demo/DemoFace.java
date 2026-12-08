package de.officecompanion.demo;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Simuliertes Gesicht für den Demo-Modus: das kanonische Gesichtsmodell von MediaPipe (468 Punkte,
 * dieselben Indizes wie Face Mesh) wird für eine Kopfhaltung in ein virtuelles Kamerabild projiziert.
 * Dazu kommen die 10 Iris-Punkte, die 5 Punkte des Detektors und der Rahmen – also genau das, was die
 * echte Erkennung an das Frontend schickt.
 */
final class DemoFace {

    /** Virtuelles Kamerabild (das Frontend nimmt ohne Video 4:3 an). */
    static final float WIDTH = 640f;
    static final float HEIGHT = 480f;

    private static final int MODEL_POINTS = 468;
    private static final int ALL_POINTS = 478;
    /** Breite des Modells in cm (Wange bis Wange). */
    private static final float MODEL_WIDTH = 15.5f;
    private static final float[][] MODEL = load();
    private static final int[] RIGHT_EYE = {33, 133};
    private static final int[] LEFT_EYE = {362, 263};
    private static final float UPPER_LIP_Y = MODEL[13][1];

    /**
     * Kopfhaltung im Bild.
     *
     * @param cx    Mitte des Gesichts (Pixel)
     * @param cy    Mitte des Gesichts (Pixel)
     * @param width Gesichtsbreite in Pixeln
     * @param yaw   Drehung in Grad, positiv = die Person dreht den Kopf nach links (ihrer Sicht)
     * @param pitch Nicken in Grad, positiv = nach oben
     * @param roll  Neigung in Grad
     * @param mouth Mundöffnung 0..1
     * @param blink Lidschluss 0..1
     */
    record Pose(float cx, float cy, float width, float yaw, float pitch, float roll, float mouth, float blink) {
    }

    /** Ergebnis in Bildpixeln: 478 Punkte (x, y …), 5 Detektorpunkte, Rahmen (x1, y1, x2, y2). */
    record Projection(float[] mesh, float[] fivePoints, float[] box) {
    }

    private DemoFace() {
    }

    static Projection project(Pose p) {
        float[][] pts = new float[ALL_POINTS][];
        for (int i = 0; i < MODEL_POINTS; i++) {
            pts[i] = MODEL[i].clone();
        }
        openMouth(pts, p.mouth());
        float[] rightIris = iris(pts, RIGHT_EYE);
        float[] leftIris = iris(pts, LEFT_EYE);
        closeEyes(pts, p.blink());
        float irisSquash = 1f - 0.85f * p.blink();
        addIris(pts, 468, rightIris, irisSquash);
        addIris(pts, 473, leftIris, irisSquash);

        float scale = p.width() / MODEL_WIDTH;
        double yaw = Math.toRadians(p.yaw());
        double pitch = Math.toRadians(p.pitch());
        double roll = Math.toRadians(p.roll());
        float cy1 = (float) Math.cos(yaw);
        float sy1 = (float) Math.sin(yaw);
        float cp = (float) Math.cos(pitch);
        float sp = (float) Math.sin(pitch);
        float cr = (float) Math.cos(roll);
        float sr = (float) Math.sin(roll);

        float[] mesh = new float[ALL_POINTS * 2];
        float minX = Float.MAX_VALUE;
        float minY = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE;
        float maxY = -Float.MAX_VALUE;
        for (int i = 0; i < ALL_POINTS; i++) {
            float x = pts[i][0];
            float y = pts[i][1] - 0.5f; // Drehpunkt etwa in der Kopfmitte
            float z = pts[i][2] - 1.5f;
            // Gieren (um y): Nase wandert nach +x
            float x1 = x * cy1 + z * sy1;
            float z1 = -x * sy1 + z * cy1;
            // Nicken (um x): Nase wandert nach +y
            float y2 = y * cp + z1 * sp;
            float z2 = -y * sp + z1 * cp;
            // Neigen (um z)
            float x3 = x1 * cr - y2 * sr;
            float y3 = x1 * sr + y2 * cr;
            // schwache Perspektive: nähere Punkte etwas größer
            float k = scale * (1f + z2 / 60f);
            float px = p.cx() + x3 * k;
            float py = p.cy() - y3 * k;
            mesh[2 * i] = px;
            mesh[2 * i + 1] = py;
            if (i < MODEL_POINTS) {
                minX = Math.min(minX, px);
                maxX = Math.max(maxX, px);
                minY = Math.min(minY, py);
                maxY = Math.max(maxY, py);
            }
        }
        float[] five = {
                mid(mesh, RIGHT_EYE[0], RIGHT_EYE[1], 0), mid(mesh, RIGHT_EYE[0], RIGHT_EYE[1], 1),
                mid(mesh, LEFT_EYE[0], LEFT_EYE[1], 0), mid(mesh, LEFT_EYE[0], LEFT_EYE[1], 1),
                mesh[2], mesh[3],
                mesh[2 * 61], mesh[2 * 61 + 1],
                mesh[2 * 291], mesh[2 * 291 + 1]};
        return new Projection(mesh, five, new float[] {minX, minY, maxX, maxY});
    }

    /** Unterkiefer senkt sich: alles unterhalb der Oberlippe, zur Seite hin weniger. */
    private static void openMouth(float[][] pts, float amount) {
        if (amount <= 0f) {
            return;
        }
        for (int i = 0; i < MODEL_POINTS; i++) {
            float[] v = pts[i];
            float below = UPPER_LIP_Y - v[1];
            if (below <= 0f) {
                continue;
            }
            float w = Math.min(1f, below / 0.6f);
            float side = Math.abs(v[0]);
            float h = side <= 3f ? 1f : Math.max(0f, 1f - (side - 3f) / 4.5f);
            v[1] -= amount * 1.4f * w * h;
        }
    }

    /** Oberlid senkt sich auf die Augenmitte. */
    private static void closeEyes(float[][] pts, float amount) {
        if (amount <= 0f) {
            return;
        }
        for (int[] eye : new int[][] {RIGHT_EYE, LEFT_EYE}) {
            float[] a = MODEL[eye[0]];
            float[] b = MODEL[eye[1]];
            float cx = (a[0] + b[0]) / 2f;
            float cy = (a[1] + b[1]) / 2f;
            float rx = Math.abs(a[0] - b[0]) / 2f + 0.3f;
            float ry = rx * 0.6f;
            for (int i = 0; i < MODEL_POINTS; i++) {
                float[] v = pts[i];
                float dx = (v[0] - cx) / rx;
                float dy = (v[1] - cy) / ry;
                float d = dx * dx + dy * dy;
                if (d < 1f && v[1] > cy - 0.05f) {
                    float f = amount * (1f - d * 0.5f);
                    v[1] = v[1] + (cy - 0.15f - v[1]) * f;
                }
            }
        }
    }

    /** Irismitte (Modellkoordinaten): Augenmitte, leicht nach vorn auf die Hornhaut. */
    private static float[] iris(float[][] pts, int[] eye) {
        float[] a = pts[eye[0]];
        float[] b = pts[eye[1]];
        float width = Math.abs(a[0] - b[0]);
        return new float[] {(a[0] + b[0]) / 2f, (a[1] + b[1]) / 2f + 0.05f, (a[2] + b[2]) / 2f + 0.25f, width * 0.21f};
    }

    /** Mitte und vier Randpunkte (rechts, oben, links, unten) wie bei Face Mesh. */
    private static void addIris(float[][] pts, int first, float[] iris, float squash) {
        float r = iris[3];
        pts[first] = new float[] {iris[0], iris[1], iris[2]};
        pts[first + 1] = new float[] {iris[0] + r, iris[1], iris[2]};
        pts[first + 2] = new float[] {iris[0], iris[1] + r * squash, iris[2]};
        pts[first + 3] = new float[] {iris[0] - r, iris[1], iris[2]};
        pts[first + 4] = new float[] {iris[0], iris[1] - r * squash, iris[2]};
    }

    private static float mid(float[] mesh, int a, int b, int axis) {
        return (mesh[2 * a + axis] + mesh[2 * b + axis]) / 2f;
    }

    private static float[][] load() {
        try (InputStream in = DemoFace.class.getResourceAsStream("/demo/canonical_face_model.txt")) {
            if (in == null) {
                throw new IllegalStateException("Resource demo/canonical_face_model.txt missing");
            }
            var reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            List<float[]> points = new ArrayList<>();
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.strip();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                String[] parts = line.split("\\s+");
                points.add(new float[] {Float.parseFloat(parts[0]), Float.parseFloat(parts[1]), Float.parseFloat(parts[2])});
            }
            if (points.size() != MODEL_POINTS) {
                throw new IllegalStateException("Expected " + MODEL_POINTS + " face model points, found " + points.size());
            }
            return points.toArray(new float[0][]);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
