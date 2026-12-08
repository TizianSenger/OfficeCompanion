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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

    private static final Logger log = LoggerFactory.getLogger(FaceService.class);

    private final OfficeCompanionProperties props;
    private final KnownFaces knownFaces;
    private volatile ScrfdDetector detector;
    private volatile ArcFaceEmbedder embedder;
    private volatile FaceMeshDetector landmarks;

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
                throw new IllegalStateException("Face model missing: " + p + " – please run start.bat, it downloads it.");
            }
        }
        var env = OrtEnvironment.getEnvironment();
        var options = new OrtSession.SessionOptions();
        int threads = face.threads() > 0 ? face.threads() : Math.max(2, Math.min(8, Runtime.getRuntime().availableProcessors() / 2));
        options.setIntraOpNumThreads(threads);
        options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
        // Drei Modelle laufen direkt nacheinander, jedes mit eigenem Thread-Pool: Warten die Threads aktiv
        // ("spinning") auf Arbeit, blockieren sich die Pools gegenseitig und die CPU ist voll ausgelastet.
        options.addConfigEntry("session.intra_op.allow_spinning", "0");
        // Nur echte Fehler loggen: SCRFD meldet sonst bei jedem Bild, dass die Ausgabeform nicht zur
        // exportierten Eingabegröße passt (gewollt – wir rechnen mit 480 statt 640).
        options.setSessionLogLevel(ai.onnxruntime.OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR);
        var newDetector = new ScrfdDetector(env, env.createSession(det.toString(), options), face.detectorSize(),
                face.detectionThreshold());
        var newEmbedder = new ArcFaceEmbedder(env, env.createSession(rec.toString(), options));
        // Aufwärmen mit einem leeren Bild (die ersten Läufe sind deutlich langsamer).
        var blank = new RgbImage(640, 480, new int[640 * 480]);
        newDetector.detect(blank);
        newEmbedder.embed(blank, new float[] {280, 200, 360, 200, 320, 240, 290, 290, 350, 290});
        detector = newDetector;
        embedder = newEmbedder;
        landmarks = loadLandmarks(env, options, dir);
        return describe();
    }

    private String describe() {
        return "SCRFD " + props.face().detectorSize() + " + ArcFace" + (landmarks != null ? " + face mesh" : "") + " · CPU";
    }

    public List<DetectedFace> detect(RgbImage image) throws OrtException {
        return detector.detect(image);
    }

    /** Das Gesichtsnetz-Modell ist optional: fehlt es, zeigt die Anzeige nur die 5 Punkte des Detektors. */
    private FaceMeshDetector loadLandmarks(OrtEnvironment env, OrtSession.SessionOptions options, Path dir) {
        String file = props.face().landmarkFile();
        if (file == null || file.isBlank() || !Files.isRegularFile(dir.resolve(file))) {
            return null;
        }
        try {
            var detector = new FaceMeshDetector(env, env.createSession(dir.resolve(file).toString(), options));
            detector.detect(new RgbImage(640, 480, new int[640 * 480]), new float[] {270, 170, 370, 310}, null);
            return detector;
        } catch (OrtException | RuntimeException e) {
            log.warn("Landmark model {} could not be loaded, showing 5 points only: {}", file, e.getMessage());
            return null;
        }
    }

    public boolean hasMesh() {
        return landmarks != null;
    }

    /** 478 Gesichtspunkte (Bildkoordinaten) für die Anzeige, oder null ohne Modell bzw. ohne Gesicht. */
    public float[] mesh(RgbImage image, float[] box, float[] fivePoints) throws OrtException {
        FaceMeshDetector l = landmarks;
        return l == null ? null : l.detect(image, box, fivePoints);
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
        if (landmarks != null) {
            landmarks.close();
        }
        detector = null;
        embedder = null;
        landmarks = null;
    }
}
