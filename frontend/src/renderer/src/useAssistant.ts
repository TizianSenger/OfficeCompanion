import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { AudioPlayer } from './audio/AudioPlayer'
import { levels } from './audio/levels'
import { useCamera } from './camera/useCamera'
import { DEMO, playVisitor } from './demo'
import { VoiceInput } from './audio/VoiceInput'
import { BackendClient, type ConnectionState } from './ws/BackendClient'
import {
  BinaryFrameType,
  type Activity,
  type DialogState,
  type EnrollmentMessage,
  type FaceBox,
  type MyDataMessage,
  type ServerMessage,
  type ServiceStatus,
  type StageCard
} from './ws/protocol'

const BACKEND_URL = import.meta.env['VITE_BACKEND_WS_URL'] ?? 'ws://127.0.0.1:8765/ws'
const BARGE_IN_KEY = 'officecompanion.bargeIn'

export interface ChatEntry {
  id: string
  role: 'user' | 'assistant' | 'system' | 'notice'
  turnId?: number
  text: string
  /** Runde wurde abgebrochen, bevor geantwortet wurde – nächster Text ersetzt diesen Eintrag. */
  superseded?: boolean
}

/** Karte auf der Bühne (neueste zuletzt). */
export interface StageEntry {
  id: string
  turnId: number
  card: StageCard
}

const MAX_STAGE_CARDS = 8

export interface TurnMetrics {
  sttMs?: number
  llmFirstTokenMs?: number
  firstAudioMs?: number
  totalMs?: number
}

export type MicState = 'off' | 'starting' | 'on' | 'error'

export interface PresenceInfo {
  present: boolean
  label: string | null
  known: boolean
}

let entryCounter = 0
const nextId = () => `e${++entryCounter}`

export function useAssistant() {
  const client = useMemo(() => new BackendClient(BACKEND_URL), [])
  const player = useMemo(() => new AudioPlayer(), [])
  const voice = useRef<VoiceInput | null>(null)

  const [connection, setConnection] = useState<ConnectionState>('connecting')
  const [dialogState, setDialogState] = useState<DialogState>('IDLE')
  const [activity, setActivity] = useState<Activity>('IDLE')
  const [userSpeaking, setUserSpeaking] = useState(false)
  const [services, setServices] = useState<ServiceStatus[]>([])
  const [chat, setChat] = useState<ChatEntry[]>([])
  const [metrics, setMetrics] = useState<TurnMetrics | null>(null)
  const [micState, setMicState] = useState<MicState>('off')
  const [micError, setMicError] = useState<string | null>(null)
  const [micMuted, setMicMuted] = useState(false)
  const [bargeIn, setBargeInState] = useState(() => localStorage.getItem(BARGE_IN_KEY) === 'true')
  const [playing, setPlaying] = useState(false)
  const [faces, setFaces] = useState<FaceBox[]>([])
  const [faceMs, setFaceMs] = useState<number | null>(null)
  const [presence, setPresence] = useState<PresenceInfo>({ present: false, label: null, known: false })
  const [enrollment, setEnrollment] = useState<EnrollmentMessage | null>(null)
  const [myData, setMyData] = useState<MyDataMessage | null>(null)
  const [stage, setStage] = useState<StageEntry[]>([])
  const [demoCaption, setDemoCaption] = useState<string | null>(null)
  const [visitorLine, setVisitorLine] = useState<string | null>(null)
  const camera = useCamera(client, connection)

  useEffect(() => {
    levels.speaker = () => player.level()
  }, [player])

  const bargeInRef = useRef(bargeIn)
  bargeInRef.current = bargeIn
  const mutedRef = useRef(micMuted)
  mutedRef.current = micMuted

  // ---- Backend-Nachrichten -------------------------------------------------------------
  useEffect(() => {
    const offState = client.onState(setConnection)
    const offAudio = client.onAudio((turnId, wav) => player.enqueue(turnId, wav))
    let stopVisitor: (() => void) | null = null
    let visitorTimer = 0
    const offMsg = client.onMessage((msg: ServerMessage) => {
      switch (msg.type) {
        case 'status':
          setDialogState(msg.dialogState)
          setActivity(msg.activity)
          break
        case 'services':
          setServices(msg.services)
          break
        case 'transcript':
          setUserSpeaking(false)
          setChat((c) => {
            const last = c[c.length - 1]
            const entry: ChatEntry = { id: nextId(), role: 'user', turnId: msg.turnId, text: msg.text }
            return last?.role === 'user' && last.superseded ? [...c.slice(0, -1), entry] : [...c, entry]
          })
          break
        case 'assistant_text':
          setChat((c) => {
            const idx = c.findIndex((e) => e.role === 'assistant' && e.turnId === msg.turnId)
            if (idx < 0) {
              return [...c, { id: nextId(), role: 'assistant', turnId: msg.turnId, text: msg.text }]
            }
            const updated = { ...c[idx], text: msg.done ? msg.text : c[idx].text + msg.text }
            return [...c.slice(0, idx), updated, ...c.slice(idx + 1)]
          })
          break
        case 'tts_end':
          player.markEnd(msg.turnId)
          break
        case 'stop_audio':
          player.stop(msg.turnId)
          setChat((c) => {
            const answered = c.some((e) => e.role === 'assistant' && e.turnId === msg.turnId)
            if (answered) return c
            return c.map((e) => (e.role === 'user' && e.turnId === msg.turnId ? { ...e, superseded: true } : e))
          })
          break
        case 'metrics':
          setMetrics(msg)
          break
        case 'faces':
          setFaces(msg.faces)
          setFaceMs(msg.ms)
          break
        case 'presence':
          setPresence({ present: msg.present, label: msg.label, known: msg.known })
          if (!msg.known) setMyData(null) // Daten nur zeigen, solange die Person erkannt ist
          break
        case 'enrollment':
          setEnrollment(msg)
          if (msg.stage === 'done' || msg.stage === 'aborted') {
            window.setTimeout(() => setEnrollment((e) => (e === msg ? null : e)), 4000)
          }
          break
        case 'my_data':
          setMyData(msg)
          break
        case 'web_fetch': {
          // Wetter-Werkzeug: Abfrage über den Hauptprozess (dessen Netzwerk kann den Firmen-Proxy)
          const { id, url } = msg
          const web = window.officeCompanion?.web
          const done = (r: { status: number; body: string | null; error: string | null }) =>
            client.send({ type: 'web_fetch_result', id, ...r })
          if (!web) done({ status: 0, body: null, error: 'Not available outside the app' })
          else
            web.fetch(url).then(done, (e: unknown) => done({ status: 0, body: null, error: String(e) }))
          break
        }
        case 'stage':
          setStage((s) => [...s, { id: msg.id, turnId: msg.turnId, card: msg.card }].slice(-MAX_STAGE_CARDS))
          break
        case 'stage_clear':
          setStage([])
          break
        case 'notice':
          setChat((c) => [...c, { id: nextId(), role: 'notice', text: msg.text }])
          break
        case 'error':
          setChat((c) => [...c, { id: nextId(), role: 'system', text: msg.message }])
          break
        case 'demo':
          setDemoCaption(msg.caption)
          break
        case 'demo_speech':
          // Demo: die simulierte Besucherin spricht – wie eine Person vor dem Mikrofon
          stopVisitor?.()
          window.clearTimeout(visitorTimer)
          setVisitorLine(msg.text)
          setUserSpeaking(true)
          stopVisitor = playVisitor(msg.audio, msg.rate, () => {
            stopVisitor = null
            setUserSpeaking(false)
            visitorTimer = window.setTimeout(() => setVisitorLine(null), 1500)
          })
          break
      }
    })
    client.start()
    return () => {
      stopVisitor?.()
      window.clearTimeout(visitorTimer)
      offState()
      offAudio()
      offMsg()
      client.stop()
    }
  }, [client, player])

  // ---- Wiedergabe: fertig melden, Mikrofon während der Ausgabe ggf. pausieren ---------
  useEffect(() => {
    player.onDrained = (turnId) => client.send({ type: 'playback_done', turnId })
    player.onPlayingChange = (isPlaying) => {
      setPlaying(isPlaying)
      if (bargeInRef.current || mutedRef.current) return
      // Ohne Unterbrechen: nicht zuhören, solange der Assistent spricht (kein Echo).
      if (isPlaying) void voice.current?.pause()
      else void voice.current?.resume()
    }
  }, [client, player])

  // ---- Mikrofon + VAD --------------------------------------------------------------------
  const micGeneration = useRef(0)
  const startMic = useCallback(async () => {
    if (voice.current) return
    const generation = ++micGeneration.current
    setMicState('starting')
    setMicError(null)
    const input = new VoiceInput()
    try {
      await input.start({
        onSpeechStart: () => {
          setUserSpeaking(true)
          if (player.playing) player.stop()
          client.send({ type: 'speech_start' })
        },
        onUtterance: (pcm) => {
          setUserSpeaking(false)
          client.sendBinary(BinaryFrameType.UTTERANCE_AUDIO, pcm)
        },
        onMisfire: () => setUserSpeaking(false)
      })
      if (generation !== micGeneration.current) {
        await input.destroy() // inzwischen abgemeldet (z. B. React StrictMode)
        return
      }
      voice.current = input
      setMicState('on')
    } catch (e) {
      console.error(e)
      setMicState('error')
      setMicError(e instanceof Error ? e.message : String(e))
    }
  }, [client, player])

  useEffect(() => {
    if (DEMO) return // Demo: die Besucherin ist simuliert, das Mikrofon bleibt aus
    void startMic()
    return () => {
      micGeneration.current++
      void voice.current?.destroy()
      voice.current = null
    }
  }, [startMic])

  const toggleMute = useCallback(() => {
    setMicMuted((m) => {
      const muted = !m
      if (muted) void voice.current?.pause()
      else void voice.current?.resume()
      return muted
    })
  }, [])

  const setBargeIn = useCallback((value: boolean) => {
    localStorage.setItem(BARGE_IN_KEY, String(value))
    setBargeInState(value)
  }, [])

  const sendText = useCallback(
    (text: string) => {
      client.send({ type: 'user_text', text })
    },
    [client]
  )

  const cancel = useCallback(() => {
    player.stop()
    client.send({ type: 'cancel' })
  }, [client, player])

  const reset = useCallback(() => {
    player.stop()
    client.send({ type: 'reset_conversation' })
    setChat([])
    setMetrics(null)
  }, [client, player])

  const startEnrollment = useCallback(() => client.send({ type: 'enrollment_start' }), [client])
  const answerConsent = useCallback((yes: boolean) => client.send({ type: 'enrollment_consent', yes }), [client])
  const cancelEnrollment = useCallback(() => client.send({ type: 'enrollment_cancel' }), [client])
  const requestMyData = useCallback(() => client.send({ type: 'my_data_request' }), [client])
  const closeMyData = useCallback(() => setMyData(null), [])
  const deleteMyMemory = useCallback((id: number) => client.send({ type: 'delete_my_memory', id }), [client])
  const forgetMe = useCallback(() => {
    setMyData(null)
    client.send({ type: 'forget_me' })
  }, [client])

  const shownActivity: Activity = userSpeaking ? 'LISTENING' : activity

  return {
    connection,
    dialogState,
    activity: shownActivity,
    services,
    chat,
    metrics,
    micState,
    micError,
    micMuted,
    bargeIn,
    playing,
    sendText,
    cancel,
    reset,
    toggleMute,
    setBargeIn,
    faces: camera.state === 'on' ? faces : [],
    enrollment,
    myData,
    startEnrollment,
    answerConsent,
    cancelEnrollment,
    requestMyData,
    closeMyData,
    deleteMyMemory,
    forgetMe,
    faceMs,
    presence,
    camera,
    stage,
    dismissStage: (id: string) => setStage((s) => s.filter((e) => e.id !== id)),
    retryMic: startMic,
    demo: { active: DEMO, caption: demoCaption, visitorLine }
  }
}
