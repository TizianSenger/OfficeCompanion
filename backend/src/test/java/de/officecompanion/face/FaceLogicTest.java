package de.officecompanion.face;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class FaceLogicTest {

    private static final long SECOND = 1_000_000_000L;

    @Test
    void similarityTransformRecoversRotationScaleAndShift() {
        // dst = 2 * R(30°) * src + (5, -3)
        double angle = Math.toRadians(30);
        float a = (float) (2 * Math.cos(angle));
        float b = (float) (2 * Math.sin(angle));
        float[] src = {0, 0, 10, 0, 0, 10, 7, 3, 2, 9};
        float[] dst = new float[src.length];
        for (int i = 0; i < src.length / 2; i++) {
            float x = src[2 * i];
            float y = src[2 * i + 1];
            dst[2 * i] = a * x - b * y + 5;
            dst[2 * i + 1] = b * x + a * y - 3;
        }
        float[] m = ArcFaceEmbedder.similarity(src, dst);
        assertThat(m[0]).isCloseTo(a, within(1e-4f));
        assertThat(m[1]).isCloseTo(b, within(1e-4f));
        assertThat(m[2]).isCloseTo(5f, within(1e-3f));
        assertThat(m[3]).isCloseTo(-3f, within(1e-3f));
    }

    @Test
    void cosineOfNormalizedVectors() {
        float[] v = ArcFaceEmbedder.normalize(new float[] {3, 4});
        assertThat(ArcFaceEmbedder.cosine(v, v)).isCloseTo(1f, within(1e-6f));
        assertThat(ArcFaceEmbedder.cosine(v, ArcFaceEmbedder.normalize(new float[] {-4, 3}))).isCloseTo(0f, within(1e-6f));
    }

    private static DetectedFace face(float x, float y, float size) {
        return new DetectedFace(new float[] {x, y, x + size, y + size}, 0.9f, new float[10]);
    }

    @Test
    void trackerIdentifiesOnlyNewFacesAndReidentifiesPrimaryPeriodically() throws Exception {
        var tracker = new FaceTracker(3 * SECOND);
        var calls = new AtomicInteger();
        FaceTracker.Identifier id = f -> {
            calls.incrementAndGet();
            return Identity.GUEST;
        };
        tracker.update(List.of(face(100, 100, 120)), 0, id);
        tracker.update(List.of(face(104, 102, 120)), SECOND / 2, id);   // dieselbe Person, leicht bewegt
        tracker.update(List.of(face(108, 101, 121)), SECOND, id);
        assertThat(calls).hasValue(1);

        var tracks = tracker.update(List.of(face(110, 100, 120), face(400, 100, 80)), 2 * SECOND, id); // zweite Person
        assertThat(calls).hasValue(2);
        assertThat(tracks).hasSize(2);
        assertThat(tracks.getFirst().box()[0]).isEqualTo(110f); // größtes Gesicht zuerst

        tracker.update(List.of(face(112, 100, 120), face(402, 100, 80)), 4 * SECOND, id); // Hauptgesicht > 3 s
        assertThat(calls).hasValue(3);
    }

    @Test
    void presenceNeedsOneSecondInViewAndTimeoutToLeave() {
        var presence = new PresenceTracker(SECOND, 6 * SECOND);
        var events = new ArrayList<PresenceTracker.Event>();
        long t = 0;
        long step = SECOND / 10; // 10 Bilder pro Sekunde
        events.add(presence.update(Identity.GUEST, t));                 // erstes Bild
        events.add(presence.update(Identity.GUEST, t += step * 3));     // 0,3 s: noch nicht
        events.add(presence.update(null, t += SECOND));                 // weg (vorbeigelaufen)
        events.add(presence.update(Identity.GUEST, t += step));         // neu ins Bild
        events.add(presence.update(Identity.GUEST, t += step * 5));     // 0,5 s
        events.add(presence.update(null, t += step * 2));               // kurz weggedreht (Toleranz)
        events.add(presence.update(Identity.GUEST, t += step * 2));     // 0,9 s
        events.add(presence.update(Identity.GUEST, t += step * 2));     // 1,1 s: angekommen
        events.add(presence.update(null, t += SECOND));
        events.add(presence.update(Identity.GUEST, t += SECOND));       // wieder da: kein neues Ereignis
        events.add(presence.update(null, t += 3 * SECOND));
        events.add(presence.update(null, t += 4 * SECOND));             // > 6 s ohne Gesicht: gegangen

        assertThat(events).filteredOn(e -> e != null).hasSize(2);
        assertThat(events.get(7)).isInstanceOf(PresenceTracker.Event.Arrived.class);
        assertThat(events.get(11)).isInstanceOf(PresenceTracker.Event.Left.class);
    }
    @Test
    void similarityChangesOfSamePersonAreNoIdentityChange() {
        var presence = new PresenceTracker(0, 6 * SECOND);
        var anna1 = new Identity(true, 7L, "Anna", 0.61f);
        var anna2 = new Identity(true, 7L, "Anna", 0.58f);
        assertThat(presence.update(anna1, 0)).isInstanceOf(PresenceTracker.Event.Arrived.class);
        assertThat(presence.update(anna2, SECOND)).isNull();
        assertThat(presence.update(Identity.GUEST, 2 * SECOND)).isInstanceOf(PresenceTracker.Event.IdentityChanged.class);
    }
}
