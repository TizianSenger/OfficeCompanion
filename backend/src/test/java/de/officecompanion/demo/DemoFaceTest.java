package de.officecompanion.demo;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.jupiter.api.Test;

class DemoFaceTest {

    private static DemoFace.Projection project(float yaw, float pitch, float mouth, float blink) {
        return DemoFace.project(new DemoFace.Pose(320, 240, 185, yaw, pitch, 0, mouth, blink));
    }

    private static float x(DemoFace.Projection p, int i) {
        return p.mesh()[2 * i];
    }

    private static float y(DemoFace.Projection p, int i) {
        return p.mesh()[2 * i + 1];
    }

    @Test
    void projectsAllMeshAndIrisPointsAroundTheCentre() {
        var p = project(0, 0, 0, 0);
        assertThat(p.mesh()).hasSize(478 * 2);
        assertThat(p.fivePoints()).hasSize(10);
        float[] b = p.box();
        assertThat(b[2] - b[0]).isBetween(170f, 215f); // Gesichtsbreite ~ 185 px
        // Bildkoordinaten: Stirn oben (kleines y), Kinn unten; rechtes Auge der Person links im Bild
        assertThat(y(p, 10)).isLessThan(y(p, 1)).isLessThan(y(p, 152));
        assertThat(x(p, 33)).isLessThan(320f);
        assertThat(x(p, 263)).isGreaterThan(320f);
        // Iris sitzt im Auge
        assertThat(x(p, 468)).isBetween(x(p, 33), x(p, 133));
        assertThat(x(p, 473)).isBetween(x(p, 362), x(p, 263));
        // Detektor-Punkte: linkes Auge im Bild zuerst
        assertThat(p.fivePoints()[0]).isLessThan(p.fivePoints()[2]);
    }

    @Test
    void turningLeftMovesTheNoseToTheImageRightAndLookingUpMovesItUp() {
        var straight = project(0, 0, 0, 0);
        var left = project(24, 0, 0, 0);
        var up = project(0, 16, 0, 0);
        float noseOffsetStraight = x(straight, 1) - (x(straight, 234) + x(straight, 454)) / 2;
        float noseOffsetLeft = x(left, 1) - (x(left, 234) + x(left, 454)) / 2;
        assertThat(noseOffsetLeft).isGreaterThan(noseOffsetStraight + 10);
        assertThat(y(up, 1) - y(up, 168)).isLessThan(y(straight, 1) - y(straight, 168));
    }

    @Test
    void openMouthLowersTheChinButNotTheUpperLip() {
        var closed = project(0, 0, 0, 0);
        var open = project(0, 0, 1, 0);
        assertThat(y(open, 152)).isGreaterThan(y(closed, 152) + 10);
        assertThat(y(open, 14)).isGreaterThan(y(closed, 14) + 10);
        assertThat(y(open, 13)).isEqualTo(y(closed, 13));
    }

    @Test
    void blinkClosesTheUpperLid() {
        var open = project(0, 0, 0, 0);
        var shut = project(0, 0, 0, 1);
        assertThat(y(shut, 159)).isGreaterThan(y(open, 159) + 2);
    }

    @Test
    void audioIsResampledTo16kHzAndHasAnEnvelope() {
        int rate = 22050;
        short[] pcm = new short[rate]; // 1 s: halb Stille, halb Ton
        for (int i = rate / 2; i < rate; i++) {
            pcm[i] = (short) (Math.sin(i * 2 * Math.PI * 220 / rate) * 12000);
        }
        var audio = DemoAudio.parseWav(wav(pcm, rate));
        assertThat(audio.durationMs()).isBetween(990L, 1010L);
        assertThat(audio.pcm16k().length).isBetween(31_900, 32_100);
        float[] env = audio.envelope(15);
        assertThat(env.length).isBetween(15, 16);
        assertThat(env[2]).isZero();
        assertThat(env[12]).isGreaterThan(0.8f);
    }

    private static byte[] wav(short[] pcm, int rate) {
        ByteBuffer b = ByteBuffer.allocate(44 + pcm.length * 2).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes()).putInt(36 + pcm.length * 2).put("WAVE".getBytes());
        b.put("fmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) 1).putInt(rate).putInt(rate * 2)
                .putShort((short) 2).putShort((short) 16);
        b.put("data".getBytes()).putInt(pcm.length * 2);
        for (short s : pcm) {
            b.putShort(s);
        }
        return b.array();
    }
}
