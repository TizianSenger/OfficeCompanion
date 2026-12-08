package de.officecompanion.face;

/**
 * Entscheidet, ob jemand vor dem Terminal steht: anwesend erst nach {@code arriveNanos} ununterbrochen im
 * Bild (nicht nur vorbeigelaufen), gegangen erst nach {@code leaveNanos} ohne Gesicht. Zeitbasiert, damit
 * es unabhängig von der Bildrate funktioniert.
 *
 * <p>Nicht-Ziel: Es wird nicht festgehalten, wer wann da war – nur der aktuelle Zustand.
 */
public final class PresenceTracker {

    public sealed interface Event {
        record Arrived(Identity identity) implements Event {
        }

        record Left() implements Event {
        }

        record IdentityChanged(Identity identity) implements Event {
        }
    }

    /** Kurze Aussetzer (Kopf weggedreht, ein Bild ohne Treffer) unterbrechen das Ankommen nicht. */
    private static final long GAP_TOLERANCE_NANOS = 1_000_000_000L;

    private final long arriveNanos;
    private final long leaveNanos;
    private long firstSeenNanos = -1;
    private long lastFaceNanos;
    private Identity present; // null = niemand

    public PresenceTracker(long arriveNanos, long leaveNanos) {
        this.arriveNanos = arriveNanos;
        this.leaveNanos = leaveNanos;
    }

    /** @param primary Identität des Hauptgesichts im Bild, oder null wenn keines */
    public Event update(Identity primary, long now) {
        if (primary != null) {
            if (firstSeenNanos < 0 || now - lastFaceNanos > GAP_TOLERANCE_NANOS && present == null) {
                firstSeenNanos = now;
            }
            lastFaceNanos = now;
            if (present == null && now - firstSeenNanos >= arriveNanos) {
                present = primary;
                return new Event.Arrived(primary);
            }
            if (present != null && !samePerson(present, primary)) {
                present = primary;
                return new Event.IdentityChanged(primary);
            }
            return null;
        }
        if (present == null && firstSeenNanos >= 0 && now - lastFaceNanos > GAP_TOLERANCE_NANOS) {
            firstSeenNanos = -1; // nur vorbeigelaufen
        }
        if (present != null && now - lastFaceNanos > leaveNanos) {
            present = null;
            firstSeenNanos = -1;
            return new Event.Left();
        }
        return null;
    }

    static boolean samePerson(Identity a, Identity b) {
        return a.known() == b.known() && java.util.Objects.equals(a.personId(), b.personId());
    }

    public Identity present() {
        return present;
    }

    /** Kamera aus: Zustand unbekannt – ohne "gegangen" zu melden (das Gespräch läuft weiter). */
    public void reset() {
        firstSeenNanos = -1;
        present = null;
    }
}
