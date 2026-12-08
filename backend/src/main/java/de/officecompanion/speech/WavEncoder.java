package de.officecompanion.speech;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Verpackt rohes PCM (16 bit, little endian, mono) im Speicher als WAV. */
public final class WavEncoder {

    private WavEncoder() {
    }

    public static byte[] pcm16Mono(byte[] pcm, int sampleRate) {
        int byteRate = sampleRate * 2;
        ByteBuffer buf = ByteBuffer.allocate(44 + pcm.length).order(ByteOrder.LITTLE_ENDIAN);
        buf.put("RIFF".getBytes()).putInt(36 + pcm.length).put("WAVE".getBytes());
        buf.put("fmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) 1)
                .putInt(sampleRate).putInt(byteRate).putShort((short) 2).putShort((short) 16);
        buf.put("data".getBytes()).putInt(pcm.length).put(pcm);
        return buf.array();
    }
}
