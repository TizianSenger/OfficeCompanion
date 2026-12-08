package de.officecompanion.face;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/**
 * Prüft das Gesichtsnetz (MediaPipe Face Mesh V2) gegen ein echtes Foto: anatomische Punkte liegen an der
 * richtigen Stelle (Augen bei den Detektor-Augen, Stirn über den Augen, Kinn unten). Läuft nur mit
 * OC_FACE_MODELS_DIR und OC_FACE_TEST_IMAGE; mit OC_FACE_MESH_OUT wird ein Kontrollbild geschrieben.
 */
class FaceMeshIT {

    private static final Map<Integer, String> KEY = Map.ofEntries(
            Map.entry(10, "forehead"), Map.entry(152, "chin"), Map.entry(1, "nose tip"), Map.entry(168, "nose root"),
            Map.entry(33, "eye"), Map.entry(133, "eye"), Map.entry(362, "eye"), Map.entry(263, "eye"),
            Map.entry(468, "iris"), Map.entry(473, "iris"), Map.entry(61, "mouth"), Map.entry(291, "mouth"));

    @Test
    void meshCoversTheWholeFace() throws Exception {
        String dir = System.getenv("OC_FACE_MODELS_DIR");
        String imagePath = System.getenv("OC_FACE_TEST_IMAGE");
        assumeTrue(dir != null && imagePath != null, "Modelle/Testbild nicht konfiguriert");

        var env = OrtEnvironment.getEnvironment();
        var options = new OrtSession.SessionOptions();
        try (var detector = new ScrfdDetector(env, env.createSession(Path.of(dir, "det_10g.onnx").toString(), options), 640, 0.5f);
             var mesh = new FaceMeshDetector(env, env.createSession(Path.of(dir, "face_landmarks.onnx").toString(), options))) {
            BufferedImage img = ImageIO.read(Files.newInputStream(Path.of(imagePath)));
            RgbImage image = RgbImage.of(img);
            List<DetectedFace> faces = detector.detect(image);
            assertThat(faces).isNotEmpty();
            var g = img.createGraphics();
            for (DetectedFace face : faces) {
                float[] b = face.box();
                float w = b[2] - b[0];
                float[] pts = mesh.detect(image, b, face.landmarks());
                assertThat(pts).as("mesh for face at %s", b[0]).isNotNull().hasSize(956);
                float[] lm = face.landmarks();
                // Iris-Mitten bei den Detektor-Augen (Bild-links = 468, Bild-rechts = 473)
                assertThat(dist(pts, 468, lm[0], lm[1])).isLessThan(0.1f * w);
                assertThat(dist(pts, 473, lm[2], lm[3])).isLessThan(0.1f * w);
                // Stirn (10) über den Augen, Kinn (152) unter dem Mund
                float eyeY = (lm[1] + lm[3]) / 2;
                float mouthY = (lm[7] + lm[9]) / 2;
                assertThat(pts[2 * 10 + 1]).isLessThan(eyeY - 0.25f * (mouthY - eyeY));
                assertThat(pts[2 * 152 + 1]).isGreaterThan(mouthY);
                // Mundwinkel 61/291 bei den Detektor-Mundwinkeln
                assertThat(Math.min(dist(pts, 61, lm[6], lm[7]), dist(pts, 61, lm[8], lm[9]))).isLessThan(0.1f * w);

                g.setColor(new Color(0, 255, 255, 160));
                for (int i = 0; i < 478; i++) {
                    g.fillRect(Math.round(pts[2 * i]), Math.round(pts[2 * i + 1]), 1, 1);
                }
                g.setStroke(new BasicStroke(1.5f));
                g.setFont(new Font("SansSerif", Font.BOLD, 10));
                for (var e : KEY.entrySet()) {
                    int x = Math.round(pts[2 * e.getKey()]);
                    int y = Math.round(pts[2 * e.getKey() + 1]);
                    g.setColor(Color.YELLOW);
                    g.drawOval(x - 3, y - 3, 6, 6);
                    g.drawString(e.getValue(), x + 5, y - 3);
                }
            }
            g.dispose();

            // Ohne Gesicht im Ausschnitt: kein Netz
            assertThat(mesh.detect(new RgbImage(640, 480, new int[640 * 480]), new float[] {200, 150, 400, 350}, null)).isNull();

            DetectedFace first = faces.getFirst();
            long t0 = System.nanoTime();
            for (int i = 0; i < 20; i++) {
                mesh.detect(image, first.box(), first.landmarks());
            }
            System.out.printf("Face mesh: %.1f ms pro Gesicht, %d Gesichter%n", (System.nanoTime() - t0) / 1e6 / 20, faces.size());

            String out = System.getenv("OC_FACE_MESH_OUT");
            if (out != null) {
                ImageIO.write(img, "png", Path.of(out).toFile());
            }
        }
    }

    private static float dist(float[] pts, int i, float x, float y) {
        return (float) Math.hypot(pts[2 * i] - x, pts[2 * i + 1] - y);
    }
}
