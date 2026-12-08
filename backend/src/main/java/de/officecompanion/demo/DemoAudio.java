package de.officecompanion.demo;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Eine WAV-Datei der Sprachausgabe (PCM 16 bit) – umgerechnet in das Format, das das Mikrofon liefert
 * (16 kHz mono), und als Lautstärkeverlauf für die Mundbewegung des simulierten Gesichts.
 */
final class DemoAudio {

    private final short[] samples;
    private final int sampleRate;

    private DemoAudio(short[] samples, int sampleRate) {
        this.samples = samples;
        this.sampleRate = sampleRate;
    }

    static DemoAudio parseWav(byte[] wav) {
        ByteBuffer buf = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
        if (wav.length < 44 || buf.getInt(0) != 0x46464952 /* RIFF */ || buf.getInt(8) != 0x45564157 /* WAVE */) {
            throw new IllegalArgumentException("Not a WAV file");
        }
        int channels = 1;
        int rate = 22050;
        int bits = 16;
        int pos = 12;
        while (pos + 8 <= wav.length) {
            int id = buf.getInt(pos);
            int size = buf.getInt(pos + 4);
            int body = pos + 8;
            if (id == 0x20746d66) { // "fmt "
                channels = buf.getShort(body + 2);
                rate = buf.getInt(body + 4);
                bits = buf.getShort(body + 14);
            } else if (id == 0x61746164) { // "data"
                if (bits != 16) {
                    throw new IllegalArgumentException("Only 16-bit WAV is supported");
                }
                // Manche Server schreiben beim Streamen eine Platzhalter-Größe: dann bis zum Ende lesen.
                int end = size <= 0 || body + size > wav.length ? wav.length : body + size;
                int frames = (end - body) / (2 * channels);
                short[] mono = new short[frames];
                for (int f = 0; f < frames; f++) {
                    int sum = 0;
                    for (int c = 0; c < channels; c++) {
                        sum += buf.getShort(body + (f * channels + c) * 2);
                    }
                    mono[f] = (short) (sum / channels);
                }
                return new DemoAudio(mono, rate);
            }
            pos = body + size + (size & 1);
        }
        throw new IllegalArgumentException("WAV without data chunk");
    }

    long durationMs() {
        return samples.length * 1000L / sampleRate;
    }

    /** PCM 16 bit little endian, 16 kHz mono – wie die Äußerungen vom Mikrofon. */
    byte[] pcm16k() {
        int target = 16_000;
        int n = (int) ((long) samples.length * target / sampleRate);
        ByteBuffer out = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN);
        double step = (double) sampleRate / target;
        for (int i = 0; i < n; i++) {
            double src = i * step;
            int a = (int) src;
            int b = Math.min(a + 1, samples.length - 1);
            double t = src - a;
            out.putShort((short) Math.round(samples[a] * (1 - t) + samples[b] * t));
        }
        return out.array();
    }

    /** Lautstärke (0..1) je Abschnitt von {@code 1/fps} Sekunden. */
    float[] envelope(int fps) {
        int window = Math.max(1, sampleRate / fps);
        int n = (samples.length + window - 1) / window;
        float[] env = new float[n];
        float max = 1e-6f;
        for (int i = 0; i < n; i++) {
            double sum = 0;
            int from = i * window;
            int to = Math.min(samples.length, from + window);
            for (int j = from; j < to; j++) {
                double s = samples[j] / 32768.0;
                sum += s * s;
            }
            env[i] = (float) Math.sqrt(sum / Math.max(1, to - from));
            max = Math.max(max, env[i]);
        }
        for (int i = 0; i < n; i++) {
            env[i] = (float) Math.min(1.0, Math.sqrt(env[i] / max) * 1.1);
            if (env[i] < 0.15f) {
                env[i] = 0f;
            }
        }
        return env;
    }
}
