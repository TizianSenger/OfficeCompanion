package de.officecompanion.face;

/**
 * Entscheidet, ob jemand vor dem Terminal steht: anwesend erst nach {@code arriveFrames} Bildern in
 * Folge (nicht nur vorbeigelaufen), gegangen erst nach {@code leaveTimeout} ohne Gesicht.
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

    private final int arriveFrames;
    private final long leaveNanos;
    private int consecutive;
    private long lastFaceNanos;
    private Identity present; // null = niemand

    public PresenceTracker(int arriveFrames, long leaveNanos) {
        this.arriveFrames = arriveFrames;
        this.leaveNanos = leaveNanos;
    }

    /** @param primary Identität des Hauptgesichts im Bild, oder null wenn keines */
    public Event update(Identity primary, long now) {
        if (primary != null) {
            consecutive++;
            lastFaceNanos = now;
            if (present == null && consecutive >= arriveFrames) {
                present = primary;
                return new Event.Arrived(primary);
            }
            if (present != null && !samePerson(present, primary)) {
                present = primary;
                return new Event.IdentityChanged(primary);
            }
            return null;
        }
        consecutive = 0;
        if (present != null && now - lastFaceNanos > leaveNanos) {
            present = null;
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
        consecutive = 0;
        present = null;
    }
}
