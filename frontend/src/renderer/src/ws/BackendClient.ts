import { BinaryFrameType, type ClientMessage, type ServerMessage } from './protocol'

export type ConnectionState = 'connecting' | 'open' | 'closed'

type Listener = (msg: ServerMessage) => void
type StateListener = (state: ConnectionState) => void
type AudioListener = (turnId: number, wav: ArrayBuffer) => void

const CLIENT_VERSION = '0.2.0'
const MAX_BACKOFF_MS = 5_000
const PING_INTERVAL_MS = 10_000

/**
 * WebSocket-Verbindung zum Backend mit automatischem Wiederverbinden
 * (das Backend kann nach dem Frontend starten oder neu starten).
 */
export class BackendClient {
  private ws: WebSocket | null = null
  private backoff = 250
  private pingTimer: number | undefined
  private reconnectTimer: number | undefined
  private stopped = false
  private readonly listeners = new Set<Listener>()
  private readonly stateListeners = new Set<StateListener>()
  private readonly audioListeners = new Set<AudioListener>()

  constructor(private readonly url: string) {}

  start(): void {
    this.stopped = false
    this.connect()
  }

  stop(): void {
    this.stopped = true
    window.clearTimeout(this.reconnectTimer)
    window.clearInterval(this.pingTimer)
    this.ws?.close()
    this.ws = null
  }

  onMessage(listener: Listener): () => void {
    this.listeners.add(listener)
    return () => this.listeners.delete(listener)
  }

  onAudio(listener: AudioListener): () => void {
    this.audioListeners.add(listener)
    return () => this.audioListeners.delete(listener)
  }

  onState(listener: StateListener): () => void {
    this.stateListeners.add(listener)
    return () => this.stateListeners.delete(listener)
  }

  send(msg: ClientMessage): boolean {
    if (this.ws?.readyState !== WebSocket.OPEN) return false
    this.ws.send(JSON.stringify(msg))
    return true
  }

  /** Binärnachricht: 1 Byte Typ + Nutzdaten. */
  sendBinary(type: number, payload: ArrayBuffer): boolean {
    if (this.ws?.readyState !== WebSocket.OPEN) return false
    const frame = new Uint8Array(payload.byteLength + 1)
    frame[0] = type
    frame.set(new Uint8Array(payload), 1)
    this.ws.send(frame)
    return true
  }

  private connect(): void {
    this.emitState('connecting')
    const ws = new WebSocket(this.url)
    ws.binaryType = 'arraybuffer'
    this.ws = ws

    ws.onopen = () => {
      this.backoff = 250
      this.emitState('open')
      this.send({ type: 'hello', clientVersion: CLIENT_VERSION })
      this.pingTimer = window.setInterval(
        () => this.send({ type: 'ping', ts: Date.now() }),
        PING_INTERVAL_MS
      )
    }

    ws.onmessage = (event) => {
      if (event.data instanceof ArrayBuffer) {
        this.handleBinary(event.data)
        return
      }
      try {
        const msg = JSON.parse(event.data) as ServerMessage
        this.listeners.forEach((l) => l(msg))
      } catch {
        console.warn('Ungültige Nachricht vom Backend')
      }
    }

    ws.onclose = () => {
      window.clearInterval(this.pingTimer)
      this.emitState('closed')
      if (this.stopped) return
      this.reconnectTimer = window.setTimeout(() => this.connect(), this.backoff)
      this.backoff = Math.min(this.backoff * 2, MAX_BACKOFF_MS)
    }
  }

  /** TTS-Audio: 1 Byte Typ, 4 Byte turnId (big endian), dann WAV. */
  private handleBinary(data: ArrayBuffer): void {
    if (data.byteLength < 5) return
    const view = new DataView(data)
    if (view.getUint8(0) !== BinaryFrameType.TTS_AUDIO) return
    const turnId = view.getInt32(1)
    const wav = data.slice(5)
    this.audioListeners.forEach((l) => l(turnId, wav))
  }

  private emitState(state: ConnectionState): void {
    this.stateListeners.forEach((l) => l(state))
  }
}
