package de.officecompanion.face;

import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import de.officecompanion.config.OfficeCompanionProperties;
import jakarta.annotation.PreDestroy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Gesichtserkennung mit ONNX Runtime: SCRFD findet Gesichter, ArcFace berechnet Merkmalsvektoren,
 * die mit den eingewilligten Personen verglichen werden.
 *
 * <p>Datenschutz: Bilder und Vektoren werden nur im Arbeitsspeicher verarbeitet. Für Gäste wird der
 * Vektor nach dem Vergleich verworfen; es wird nichts gespeichert und nichts geloggt.
 */
@Component
public class FaceService {

    private final OfficeCompanionProperties props;
    private final KnownFaces knownFaces;
    private volatile ScrfdDetector detector;
    private volatile ArcFaceEmbedder embedder;

    public FaceService(OfficeCompanionProperties props, ObjectProvider<KnownFaces> knownFaces) {
        this.props = props;
        this.knownFaces = knownFaces.getIfAvailable(() -> (embedding, threshold) -> Optional.empty());
    }

    public OfficeCompanionProperties.Face config() {
        return props.face();
    }

    public boolean isReady() {
        return detector != null && embedder != null;
    }

    /** Lädt die Modelle und wärmt sie auf. Liefert eine Beschreibung für die Statusanzeige. */
    public synchronized String start() throws OrtException {
        if (isReady()) {
            return describe();
        }
        var face = props.face();
        Path dir = props.modelsDir().resolve("face");
        Path det = dir.resolve(face.detectorFile());
        Path rec = dir.resolve(face.recognizerFile());
        for (Path p : List.of(det, rec)) {
            if (!Files.isRegularFile(p)) {
                throw new IllegalStateException("Gesichtsmodell fehlt: " + p + " – bitte start.bat ausführen, das lädt es herunter.");
            }
        }
        var env = OrtEnvironment.getEnvironment();
        var options = new OrtSession.SessionOptions();
        int threads = face.threads() > 0 ? face.threads() : Math.max(2, Math.min(8, Runtime.getRuntime().availableProcessors() / 2));
        options.setIntraOpNumThreads(threads);
        options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
        var newDetector = new ScrfdDetector(env, env.createSession(det.toString(), options), face.detectorSize(),
                face.detectionThreshold());
        var newEmbedder = new ArcFaceEmbedder(env, env.createSession(rec.toString(), options));
        // Aufwärmen mit einem leeren Bild (die ersten Läufe sind deutlich langsamer).
        var blank = new RgbImage(640, 480, new int[640 * 480]);
        newDetector.detect(blank);
        newEmbedder.embed(blank, new float[] {280, 200, 360, 200, 320, 240, 290, 290, 350, 290});
        detector = newDetector;
        embedder = newEmbedder;
        return describe();
    }

    private String describe() {
        return "SCRFD " + props.face().detectorSize() + " + ArcFace · CPU";
    }

    public List<DetectedFace> detect(RgbImage image) throws OrtException {
        return detector.detect(image);
    }

    /** Berechnet den Vektor, vergleicht ihn und verwirft ihn wieder. */
    public Identity identify(RgbImage image, DetectedFace face) throws OrtException {
        float[] embedding = embedder.embed(image, face.landmarks());
        try {
            return knownFaces.match(embedding, props.face().matchThreshold()).orElse(Identity.GUEST);
        } finally {
            java.util.Arrays.fill(embedding, 0f);
        }
    }

    /** Für die Aufnahme in Schritt 4 (nur nach Einwilligung). */
    public float[] embed(RgbImage image, DetectedFace face) throws OrtException {
        return embedder.embed(image, face.landmarks());
    }

    @PreDestroy
    public synchronized void close() throws OrtException {
        if (detector != null) {
            detector.close();
        }
        if (embedder != null) {
            embedder.close();
        }
        detector = null;
        embedder = null;
    }
}
