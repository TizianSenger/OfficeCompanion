/**
 * Spielt die TTS-Sätze einer Runde lückenlos nacheinander ab.
 * Audio älterer oder abgebrochener Runden wird verworfen; stop() bricht sofort ab (Unterbrechen).
 */
export class AudioPlayer {
  private readonly ctx = new AudioContext()
  private readonly analyser: AnalyserNode
  private readonly levelBuffer: Float32Array<ArrayBuffer>
  private turnId = -1
  private cancelledUpTo = -1
  private nextStart = 0
  private readonly sources = new Set<AudioBufferSourceNode>()
  private decoding: Promise<void> = Promise.resolve()
  private pendingDecodes = 0
  private endReceived = false
  private drainedFor = -1
  private wasPlaying = false

  /** Wird gerufen, wenn alles Audio einer Runde abgespielt ist. */
  onDrained: (turnId: number) => void = () => {}
  onPlayingChange: (playing: boolean) => void = () => {}

  constructor() {
    // Alles läuft über einen Analyser, damit die Visualisierung zur Stimme pulsieren kann.
    this.analyser = this.ctx.createAnalyser()
    this.analyser.fftSize = 512
    this.analyser.connect(this.ctx.destination)
    this.levelBuffer = new Float32Array(this.analyser.fftSize)
  }

  /** Aktueller Ausgabepegel (0..1). */
  level(): number {
    if (this.sources.size === 0) return 0
    this.analyser.getFloatTimeDomainData(this.levelBuffer)
    let sum = 0
    for (let i = 0; i < this.levelBuffer.length; i++) sum += this.levelBuffer[i] * this.levelBuffer[i]
    return Math.min(1, Math.sqrt(sum / this.levelBuffer.length) * 4)
  }

  get playing(): boolean {
    return this.sources.size > 0 || this.pendingDecodes > 0
  }

  enqueue(turnId: number, wav: ArrayBuffer): void {
    if (turnId <= this.cancelledUpTo || turnId < this.turnId) return
    if (turnId > this.turnId) this.beginTurn(turnId)
    this.pendingDecodes++
    this.notifyPlaying()
    // Reihenfolge sichern: dekodiert wird nacheinander.
    this.decoding = this.decoding.then(async () => {
      try {
        if (this.ctx.state === 'suspended') await this.ctx.resume()
        const buffer = await this.ctx.decodeAudioData(wav)
        if (turnId === this.turnId && turnId > this.cancelledUpTo) this.play(buffer)
      } catch (e) {
        console.warn('Audio konnte nicht dekodiert werden', e)
      } finally {
        this.pendingDecodes--
        this.checkDrained()
        this.notifyPlaying()
      }
    })
  }

  /** Das Backend schickt für diese Runde nichts mehr. */
  markEnd(turnId: number): void {
    if (turnId <= this.cancelledUpTo || turnId < this.turnId) return
    if (turnId > this.turnId) this.beginTurn(turnId) // Runde ganz ohne Audio
    this.endReceived = true
    this.checkDrained()
  }

  /** Bricht die Wiedergabe ab – für die angegebene Runde oder die aktuelle. */
  stop(turnId: number = this.turnId): void {
    this.cancelledUpTo = Math.max(this.cancelledUpTo, turnId)
    if (turnId < this.turnId) return
    this.sources.forEach((s) => {
      s.onended = null
      try {
        s.stop()
      } catch {
        /* schon beendet */
      }
    })
    this.sources.clear()
    this.endReceived = false
    this.notifyPlaying()
  }

  private beginTurn(turnId: number): void {
    this.stop(this.turnId)
    this.turnId = turnId
    this.nextStart = 0
    this.endReceived = false
  }

  private play(buffer: AudioBuffer): void {
    const source = this.ctx.createBufferSource()
    source.buffer = buffer
    source.connect(this.analyser)
    const start = Math.max(this.ctx.currentTime + 0.02, this.nextStart)
    source.start(start)
    this.nextStart = start + buffer.duration
    this.sources.add(source)
    source.onended = () => {
      this.sources.delete(source)
      this.checkDrained()
      this.notifyPlaying()
    }
  }

  private checkDrained(): void {
    if (!this.endReceived || this.playing || this.drainedFor === this.turnId) return
    this.drainedFor = this.turnId
    this.onDrained(this.turnId)
  }

  private notifyPlaying(): void {
    const now = this.playing
    if (now !== this.wasPlaying) {
      this.wasPlaying = now
      this.onPlayingChange(now)
    }
  }
}
