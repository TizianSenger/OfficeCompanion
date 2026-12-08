package de.officecompanion.face;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/**
 * Prüft das 106-Punkte-Modell gegen ein echtes Foto: alle Punkte müssen in bzw. dicht an der
 * Gesichtsbox liegen und die Augen-Landmarken des Detektors treffen. Läuft nur mit OC_FACE_MODELS_DIR
 * und OC_FACE_TEST_IMAGE; mit OC_FACE_MESH_OUT wird ein Kontrollbild mit den Punkten geschrieben.
 */
class LandmarkModelIT {

    @Test
    void pointsLieOnTheFace() throws Exception {
        String dir = System.getenv("OC_FACE_MODELS_DIR");
        String imagePath = System.getenv("OC_FACE_TEST_IMAGE");
        assumeTrue(dir != null && imagePath != null, "Modelle/Testbild nicht konfiguriert");

        var env = OrtEnvironment.getEnvironment();
        var options = new OrtSession.SessionOptions();
        try (var detector = new ScrfdDetector(env, env.createSession(Path.of(dir, "det_10g.onnx").toString(), options), 640, 0.5f);
             var landmarks = new Landmark106Detector(env, env.createSession(Path.of(dir, "2d106det.onnx").toString(), options))) {
            BufferedImage img = ImageIO.read(Files.newInputStream(Path.of(imagePath)));
            RgbImage image = RgbImage.of(img);
            List<DetectedFace> faces = detector.detect(image);
            assertThat(faces).isNotEmpty();

            for (DetectedFace face : faces) {
                float[] b = face.box();
                float w = b[2] - b[0];
                float h = b[3] - b[1];
                float[] pts = landmarks.detect(image, b);
                assertThat(pts).hasSize(212);
                int inside = 0;
                for (int i = 0; i < 106; i++) {
                    float x = pts[2 * i];
                    float y = pts[2 * i + 1];
                    if (x > b[0] - 0.15f * w && x < b[2] + 0.15f * w && y > b[1] - 0.15f * h && y < b[3] + 0.15f * h) {
                        inside++;
                    }
                    img.setRGB(clampInt(x, img.getWidth()), clampInt(y, img.getHeight()), Color.GREEN.getRGB());
                }
                // Jedes Detektor-Auge hat einen der 106 Punkte in seiner Nähe
                float[] lm = face.landmarks();
                for (int eye = 0; eye < 2; eye++) {
                    float best = Float.MAX_VALUE;
                    for (int i = 0; i < 106; i++) {
                        best = Math.min(best, (float) Math.hypot(pts[2 * i] - lm[2 * eye], pts[2 * i + 1] - lm[2 * eye + 1]));
                    }
                    assertThat(best).as("Abstand zum Auge").isLessThan(0.08f * w);
                }
                System.out.printf("Gesicht %.0fx%.0f: %d/106 Punkte in der Box%n", w, h, inside);
                assertThat(inside).isGreaterThanOrEqualTo(100);
            }

            long t0 = System.nanoTime();
            for (int i = 0; i < 20; i++) {
                landmarks.detect(image, faces.getFirst().box());
            }
            System.out.printf("106 Punkte: %.1f ms pro Gesicht%n", (System.nanoTime() - t0) / 1e6 / 20);
            for (int size : new int[] {320, 480, 640}) {
                try (var d = new ScrfdDetector(env, env.createSession(Path.of(dir, "det_10g.onnx").toString(), options), size, 0.5f)) {
                    d.detect(image);
                    long t1 = System.nanoTime();
                    int found = 0;
                    for (int i = 0; i < 10; i++) {
                        found = d.detect(image).size();
                    }
                    System.out.printf("SCRFD %d: %.1f ms, %d Gesichter%n", size, (System.nanoTime() - t1) / 1e6 / 10, found);
                }
            }

            String indexOut = System.getenv("OC_FACE_INDEX_OUT");
            if (indexOut != null) {
                // Größtes Gesicht stark vergrößert mit Punktnummern – zum Zuordnen der Indizes
                DetectedFace face = faces.getFirst();
                float[] pts = landmarks.detect(image, face.box());
                float[] b = face.box();
                float side = Math.max(b[2] - b[0], b[3] - b[1]) * 1.3f;
                float ox = (b[0] + b[2]) / 2 - side / 2;
                float oy = (b[1] + b[3]) / 2 - side / 2;
                int size = 1400;
                float s = size / side;
                var big = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
                var g = big.createGraphics();
                g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g.drawImage(ImageIO.read(Files.newInputStream(Path.of(imagePath))), Math.round(-ox * s), Math.round(-oy * s),
                        Math.round(image.width() * s), Math.round(image.height() * s), null);
                g.setFont(new java.awt.Font("SansSerif", java.awt.Font.BOLD, 15));
                for (int i = 0; i < 106; i++) {
                    int x = Math.round((pts[2 * i] - ox) * s);
                    int y = Math.round((pts[2 * i + 1] - oy) * s);
                    g.setColor(Color.YELLOW);
                    g.fillOval(x - 3, y - 3, 6, 6);
                    g.setColor(Color.BLACK);
                    g.drawString(String.valueOf(i), x + 5, y + 1);
                    g.setColor(Color.CYAN);
                    g.drawString(String.valueOf(i), x + 4, y);
                }
                g.dispose();
                ImageIO.write(big, "png", Path.of(indexOut).toFile());
            }

            String out = System.getenv("OC_FACE_MESH_OUT");
            if (out != null) {
                ImageIO.write(img, "png", Path.of(out).toFile());
            }
        }
    }

    private static int clampInt(float v, int max) {
        return Math.max(0, Math.min(max - 1, Math.round(v)));
    }
}
