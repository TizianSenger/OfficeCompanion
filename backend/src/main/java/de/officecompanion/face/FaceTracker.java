package de.officecompanion.face;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Verfolgt Gesichter über aufeinanderfolgende Bilder (Überlappung der Boxen), damit ArcFace nur für
 * neue Gesichter und gelegentlich zur Kontrolle laufen muss – nicht in jedem Bild.
 * Gespeichert wird je Gesicht nur Box und Identität, kein Merkmalsvektor.
 */
public final class FaceTracker {

    public static final class Track {
        final int id;
        float[] box;
        float[] landmarks;
        float score;
        Identity identity;
        long lastIdentifiedNanos;
        long lastSeenNanos;

        Track(int id, DetectedFace face, long now) {
            this.id = id;
            this.box = face.box();
            this.landmarks = face.landmarks();
            this.score = face.score();
            this.lastSeenNanos = now;
        }

        public int id() {
            return id;
        }

        public float[] box() {
            return box;
        }

        public float[] landmarks() {
            return landmarks;
        }

        public float score() {
            return score;
        }

        public Identity identity() {
            return identity;
        }

        float area() {
            return (box[2] - box[0]) * (box[3] - box[1]);
        }
    }

    public interface Identifier {
        Identity identify(DetectedFace face) throws Exception;
    }

    private static final float MATCH_IOU = 0.3f;
    private static final long FORGET_AFTER_NANOS = 1_500_000_000L;

    private final List<Track> tracks = new ArrayList<>();
    private final long reidentifyNanos;
    private int nextId = 1;

    public FaceTracker(long reidentifyNanos) {
        this.reidentifyNanos = reidentifyNanos;
    }

    /**
     * Ordnet die Gesichter eines Bildes den bekannten Spuren zu. Neue Gesichter und das Hauptgesicht
     * (größtes, wenn die letzte Prüfung zu lange her ist) werden identifiziert.
     *
     * @return aktuelle Spuren, das größte Gesicht zuerst
     */
    public List<Track> update(List<DetectedFace> faces, long now, Identifier identifier) throws Exception {
        List<Track> seen = new ArrayList<>();
        Map<Track, DetectedFace> current = new IdentityHashMap<>();
        List<Track> free = new ArrayList<>(tracks);
        for (DetectedFace face : faces) {
            Track best = null;
            float bestIou = MATCH_IOU;
            for (Track t : free) {
                float iou = ScrfdDetector.iou(t.box, face.box());
                if (iou > bestIou) {
                    bestIou = iou;
                    best = t;
                }
            }
            if (best == null) {
                best = new Track(nextId++, face, now);
                tracks.add(best);
            } else {
                free.remove(best);
                best.box = face.box();
                best.landmarks = face.landmarks();
                best.score = face.score();
                best.lastSeenNanos = now;
            }
            seen.add(best);
            current.put(best, face);
            if (best.identity == null) {
                best.identity = identifier.identify(face);
                best.lastIdentifiedNanos = now;
            }
        }
        tracks.removeIf(t -> now - t.lastSeenNanos > FORGET_AFTER_NANOS);
        seen.sort(Comparator.comparingDouble(Track::area).reversed());

        // Regelmäßig erneut abgleichen (falls jemand anderes an dieselbe Stelle tritt oder ein Gesicht beim
        // ersten Blick schräg war): das Hauptgesicht und je Bild ein weiteres – alle Personen im Bild
        // kommen reihum dran, die Rechenzeit pro Bild bleibt begrenzt.
        if (!seen.isEmpty()) {
            Track primary = seen.getFirst();
            if (now - primary.lastIdentifiedNanos > reidentifyNanos) {
                reidentify(primary, current.get(primary), now, identifier);
            }
            Track other = null;
            for (Track t : seen.subList(1, seen.size())) {
                if (now - t.lastIdentifiedNanos > reidentifyNanos
                        && (other == null || t.lastIdentifiedNanos < other.lastIdentifiedNanos)) {
                    other = t;
                }
            }
            if (other != null) {
                reidentify(other, current.get(other), now, identifier);
            }
        }
        return seen;
    }

    private static void reidentify(Track track, DetectedFace face, long now, Identifier identifier) throws Exception {
        Identity again = identifier.identify(face);
        // Ein durchgehend verfolgtes Gesicht wechselt nicht zum Gast, nur weil es gerade
        // schräg in die Kamera schaut – nur eine andere bekannte Person ersetzt die Erkennung.
        if (again.known() || !track.identity.known()) {
            track.identity = again;
        }
        track.lastIdentifiedNanos = now;
    }

    public void reset() {
        tracks.clear();
    }
}
