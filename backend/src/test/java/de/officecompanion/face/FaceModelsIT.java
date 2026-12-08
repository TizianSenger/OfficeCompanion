package de.officecompanion.face;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/**
 * PrÃ¼ft Detektor und ArcFace gegen die echten Modelle und misst die Zeit pro Bild.
 * LÃ¤uft nur, wenn OC_FACE_MODELS_DIR (mit det_10g.onnx, w600k_r50.onnx) und OC_FACE_TEST_IMAGE
 * (Foto mit mehreren Gesichtern) gesetzt sind.
 */
class FaceModelsIT {

    @Test
    void detectsFacesAndEmbeddingsSeparatePeople() throws Exception {
        String dir = System.getenv("OC_FACE_MODELS_DIR");
        String imagePath = System.getenv("OC_FACE_TEST_IMAGE");
        assumeTrue(dir != null && imagePath != null, "Modelle/Testbild nicht konfiguriert");

        var env = OrtEnvironment.getEnvironment();
        var options = new OrtSession.SessionOptions();
        options.setIntraOpNumThreads(4);
        try (var detector = new ScrfdDetector(env, env.createSession(Path.of(dir, "det_10g.onnx").toString(), options), Integer.parseInt(System.getenv().getOrDefault("OC_FACE_DET_SIZE", "640")), 0.5f);
             var embedder = new ArcFaceEmbedder(env, env.createSession(Path.of(dir, "w600k_r50.onnx").toString(), options))) {

            BufferedImage original = ImageIO.read(Files.newInputStream(Path.of(imagePath)));
            RgbImage image = RgbImage.of(scaleTo(original, 640));
            List<DetectedFace> faces = detector.detect(image);
            System.out.println("Gefundene Gesichter: " + faces.size());
            assertThat(faces).hasSizeGreaterThanOrEqualTo(2);

            // Dasselbe Bild leicht verkleinert: gleiche Personen mÃ¼ssen sich sehr Ã¤hnlich sein.
            RgbImage smaller = RgbImage.of(scaleTo(original, 560));
            List<DetectedFace> faces2 = detector.detect(smaller);
            DetectedFace a = faces.getFirst();
            float[] ea = embedder.embed(image, a.landmarks());
            float factor = 560f / 640f;
            DetectedFace same = faces2.stream()
                    .min((f, g) -> Float.compare(dist(f, a, factor), dist(g, a, factor))).orElseThrow();
            float[] eSame = embedder.embed(smaller, same.landmarks());
            float[] eOther = embedder.embed(image, faces.get(1).landmarks());
            float simSame = ArcFaceEmbedder.cosine(ea, eSame);
            float simOther = ArcFaceEmbedder.cosine(ea, eOther);
            System.out.printf("Ã„hnlichkeit gleiche Person: %.3f, andere Person: %.3f%n", simSame, simOther);
            assertThat(simSame).isGreaterThan(0.8f);
            assertThat(simOther).isLessThan(0.35f);

            // Zeitmessung (nach AufwÃ¤rmen): Detektion + Merkmale fÃ¼r das grÃ¶ÃŸte Gesicht
            for (int i = 0; i < 3; i++) {
                embedder.embed(image, detector.detect(image).getFirst().landmarks());
            }
            int runs = 10;
            long t0 = System.nanoTime();
            for (int i = 0; i < runs; i++) {
                List<DetectedFace> f = detector.detect(image);
                embedder.embed(image, f.getFirst().landmarks());
            }
            long tDet = System.nanoTime();
            for (int i = 0; i < runs; i++) {
                detector.detect(image);
            }
            long tEnd = System.nanoTime();
            double total = (tDet - t0) / 1e6 / runs;
            double det = (tEnd - tDet) / 1e6 / runs;
            System.out.printf("Pro Bild (CPU): gesamt %.1f ms, davon Detektion %.1f ms, ArcFace %.1f ms%n", total, det, total - det);
        }
    }

    private static float dist(DetectedFace f, DetectedFace ref, float factor) {
        float dx = f.box()[0] / factor - ref.box()[0];
        float dy = f.box()[1] / factor - ref.box()[1];
        return dx * dx + dy * dy;
    }

    private static BufferedImage scaleTo(BufferedImage src, int width) {
        int height = Math.round(src.getHeight() * (float) width / src.getWidth());
        BufferedImage out = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(src, 0, 0, width, height, null);
        g.dispose();
        return out;
    }
}

