/**
 * Spielt die TTS-Sätze einer Runde lückenlos nacheinander ab.
 * Audio älterer oder abgebrochener Runden wird verworfen; stop() bricht sofort ab (Unterbrechen).
 */
export class AudioPlayer {
  private readonly ctx = new AudioContext()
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
    source.connect(this.ctx.destination)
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
