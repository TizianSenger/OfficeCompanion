/**
 * WebSocket-Protokoll zwischen Frontend und Backend.
 * Muss synchron gehalten werden mit
 * backend/src/main/java/de/officecompanion/ws/protocol/*.java
 */

export type DialogState = 'IDLE' | 'GREETING' | 'CONVERSATION' | 'ENROLLMENT' | 'FORGET'
export type Activity = 'IDLE' | 'LISTENING' | 'THINKING' | 'SPEAKING'

export interface ServiceStatus {
  name: 'llm' | 'stt' | 'tts' | 'face'
  state: 'STARTING' | 'READY' | 'ERROR'
  detail: string
}

export type ClientMessage =
  | { type: 'hello'; clientVersion: string }
  | { type: 'ping'; ts: number }
  | { type: 'user_text'; text: string }
  | { type: 'speech_start' }
  | { type: 'playback_done'; turnId: number }
  | { type: 'cancel' }
  | { type: 'reset_conversation' }
  | { type: 'camera'; on: boolean }
  | { type: 'enrollment_start' }
  | { type: 'enrollment_consent'; yes: boolean }
  | { type: 'enrollment_cancel' }
  | { type: 'my_data_request' }
  | { type: 'delete_my_memory'; id: number }
  | { type: 'forget_me' }
  | { type: 'web_fetch_result'; id: string; status: number; body: string | null; error: string | null }

export type ServerMessage =
  | { type: 'welcome'; sessionId: string; serverVersion: string }
  | { type: 'pong'; ts: number }
  | { type: 'status'; dialogState: DialogState; activity: Activity }
  | { type: 'services'; services: ServiceStatus[] }
  | { type: 'transcript'; turnId: number; text: string }
  | { type: 'assistant_text'; turnId: number; text: string; done: boolean }
  | { type: 'tts_end'; turnId: number }
  | { type: 'stop_audio'; turnId: number }
  | {
      type: 'metrics'
      turnId: number
      sttMs?: number
      llmFirstTokenMs?: number
      firstAudioMs?: number
      totalMs?: number
    }
  | { type: 'faces'; faces: FaceBox[]; ms: number }
  | { type: 'presence'; present: boolean; label: string | null; known: boolean }
  | EnrollmentMessage
  | MyDataMessage
  | { type: 'notice'; text: string }
  | { type: 'error'; message: string }
  /** Internetabfrage für das Wetter-Werkzeug – die App holt sie über ihr Netzwerk (Firmen-Proxy). */
  | { type: 'web_fetch'; id: string; url: string }

export type EnrollmentStage = 'consent' | 'name' | 'confirm_name' | 'role' | 'capture' | 'done' | 'aborted'

export interface EnrollmentMessage {
  type: 'enrollment'
  stage: EnrollmentStage
  instruction: string | null
  progress: number
  total: number
  notice: string | null
  name: string
  role: string
}

export interface MemoryItem {
  id: number
  type: 'fakt' | 'notiz' | 'gespraechszusammenfassung'
  text: string
  createdAt: string
}

export interface MyDataMessage {
  type: 'my_data'
  personId: number
  name: string
  role: string | null
  createdAt: string
  consentAt: string | null
  noticeVersion: string | null
  faceVectors: number
  memories: MemoryItem[]
  conversations: number
}

/** Gesicht im Kamerabild, Koordinaten relativ (0..1) zum unverspiegelten Bild. */
export interface FaceBox {
  /** Bleibt für dasselbe Gesicht über die Bilder gleich. */
  track: number
  x: number
  y: number
  w: number
  h: number
  /** 5 Landmarken: Augen, Nase, Mundwinkel als x0, y0, x1, y1 … */
  landmarks: number[]
  /** 106 Gesichtspunkte (Kinnlinie, Brauen, Augen, Nase, Lippen) – leer ohne Landmarkenmodell. */
  mesh: number[] | null
  score: number
  label: string
  known: boolean
  similarity: number
}

/** Erstes Byte jeder Binärnachricht. */
export const BinaryFrameType = {
  VIDEO_FRAME: 0x01,
  UTTERANCE_AUDIO: 0x02,
  TTS_AUDIO: 0x03
} as const
