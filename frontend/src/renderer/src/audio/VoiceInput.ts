import { MicVAD } from '@ricky0123/vad-web'
import { levels } from './levels'

export interface VoiceInputEvents {
  /** Sicher erkannte Sprache (nach minSpeechMs) – Grundlage fürs Unterbrechen. */
  onSpeechStart: () => void
  /** Fertige Äußerung als PCM 16 kHz, mono, 16 bit little endian. */
  onUtterance: (pcm16: ArrayBuffer) => void
  /** Zu kurz für eine Äußerung (Geräusch). */
  onMisfire: () => void
}

/**
 * Mikrofon + Silero VAD im Frontend. Alle Modelldateien kommen lokal aus /vad/
 * (siehe scripts/copy-vad-assets.mjs), nichts wird nachgeladen.
 * Audio verlässt den Rechner nie; es geht nur als fertige Äußerung ans lokale Backend.
 */
export class VoiceInput {
  private vad: MicVAD | null = null

  async start(events: VoiceInputEvents): Promise<void> {
    const assets = new URL('vad/', document.baseURI).href
    this.vad = await MicVAD.new({
      model: 'v5',
      baseAssetPath: assets,
      onnxWASMBasePath: assets,
      ortConfig: (ort) => {
        ort.env.wasm.wasmPaths = assets
        ort.env.wasm.numThreads = 1 // kein SharedArrayBuffer nötig
      },
      positiveSpeechThreshold: 0.5,
      negativeSpeechThreshold: 0.35,
      // Wie lange Stille das Ende einer Äußerung markiert – geht direkt in die Antwortlatenz ein.
      redemptionMs: 500,
      minSpeechMs: 250,
      preSpeechPadMs: 300,
      getStream: () =>
        navigator.mediaDevices.getUserMedia({
          audio: {
            channelCount: 1,
            echoCancellation: true,
            noiseSuppression: true,
            autoGainControl: true
          }
        }),
      onFrameProcessed: (_probs, frame) => {
        // Pegel fürs Visualisieren (RMS, etwas verstärkt)
        let sum = 0
        for (let i = 0; i < frame.length; i++) sum += frame[i] * frame[i]
        const rms = Math.sqrt(sum / Math.max(1, frame.length))
        levels.mic = Math.min(1, rms * 6)
      },
      onSpeechRealStart: events.onSpeechStart,
      onSpeechEnd: (audio) => events.onUtterance(floatTo16BitPcm(audio)),
      onVADMisfire: events.onMisfire,
      startOnLoad: true
    })
  }

  async pause(): Promise<void> {
    await this.vad?.pause()
  }

  async resume(): Promise<void> {
    await this.vad?.start()
  }

  async destroy(): Promise<void> {
    await this.vad?.destroy()
    this.vad = null
  }
}

function floatTo16BitPcm(samples: Float32Array): ArrayBuffer {
  const out = new DataView(new ArrayBuffer(samples.length * 2))
  for (let i = 0; i < samples.length; i++) {
    const s = Math.max(-1, Math.min(1, samples[i]))
    out.setInt16(i * 2, s < 0 ? s * 0x8000 : s * 0x7fff, true)
  }
  return out.buffer
}
