import { useCallback, useEffect, useRef, useState } from 'react'
import type { BackendClient, ConnectionState } from '../ws/BackendClient'
import { DEMO } from '../demo'
import { BinaryFrameType } from '../ws/protocol'

/** Fastest frame rate sent to the backend (it only ever processes the newest frame). */
const MIN_FRAME_INTERVAL_MS = 66
/** If the backend does not answer (e.g. face recognition still loading), send again after this. */
const ACK_TIMEOUT_MS = 500
/** Camera busy or failed: try again after this. */
const RETRY_MS = 5000
const CAMERA_KEY = 'officecompanion.camera'
const DEVICE_KEY = 'officecompanion.cameraDevice'

/** none = no camera connected (the app keeps working by voice; starts as soon as one is plugged in). */
export type CameraState = 'off' | 'starting' | 'on' | 'none' | 'error'

export interface CameraDevice {
  id: string
  label: string
}

async function listCameras(): Promise<CameraDevice[]> {
  try {
    const devices = await navigator.mediaDevices.enumerateDevices()
    return devices
      // deviceId can be empty before access was granted – still counts as a camera
      .filter((d) => d.kind === 'videoinput')
      .map((d, i) => ({ id: d.deviceId, label: d.label || `Camera ${i + 1}` }))
  } catch {
    return []
  }
}

function describe(e: unknown): string {
  if (e instanceof DOMException) {
    if (e.name === 'NotReadableError') return 'The camera is in use by another program or not responding.'
    if (e.name === 'NotAllowedError') return 'Access to the camera was denied.'
    return `${e.name}: ${e.message}`
  }
  return e instanceof Error ? e.message : String(e)
}

/**
 * Camera: shows the live image and sends JPEG frames to the local backend – as fast as the backend
 * analyses them (next frame as soon as the previous result arrived), at most ~15 per second.
 * Frames are never stored – neither here nor in the backend.
 *
 * Robust against hardware changes: no camera (state "none", starts when one is plugged in), several
 * cameras (choice is remembered; if it is missing the first one is used), camera unplugged or busy
 * (tries again automatically).
 */
export function useCamera(client: BackendClient, connection: ConnectionState) {
  const videoRef = useRef<HTMLVideoElement | null>(null)
  const streamRef = useRef<MediaStream | null>(null)
  const [enabled, setEnabledState] = useState(() => localStorage.getItem(CAMERA_KEY) !== 'false')
  const [preferred, setPreferred] = useState<string | null>(() => localStorage.getItem(DEVICE_KEY))
  const [devices, setDevices] = useState<CameraDevice[]>([])
  const [activeId, setActiveId] = useState<string | null>(null)
  // Demo-Modus: keine echte Kamera – das Backend simuliert das Bild, die Anzeige gilt als "an".
  const [state, setState] = useState<CameraState>(DEMO ? 'on' : 'off')
  const [error, setError] = useState<string | null>(null)
  const [fps, setFps] = useState(0)
  /** Changing this restarts the camera (plugged in/out, retry). */
  const [attempt, setAttempt] = useState(0)

  // Watch for cameras being plugged in or out
  useEffect(() => {
    const md = navigator.mediaDevices
    if (!md || DEMO) return
    let known = ''
    const ids = (list: CameraDevice[]) => list.map((c) => c.id).join('|')
    const refresh = () => {
      void listCameras().then((list) => {
        setDevices(list)
        // only when cameras changed (not e.g. a headset being plugged in)
        if (ids(list) !== known) {
          known = ids(list)
          setAttempt((a) => a + 1)
        }
      })
    }
    void listCameras().then((list) => {
      known = ids(list)
      setDevices(list)
    })
    md.addEventListener('devicechange', refresh)
    return () => md.removeEventListener('devicechange', refresh)
  }, [])

  // Start/stop camera
  useEffect(() => {
    let cancelled = false
    let retry = 0
    if (DEMO) return
    if (!enabled) {
      setState('off')
      setActiveId(null)
      return
    }
    const md = navigator.mediaDevices
    if (!md?.getUserMedia) {
      setState('error')
      setError('Camera access is not available.')
      return
    }
    setError(null)
    const start = async () => {
      const cameras = await listCameras()
      if (cancelled) return
      setDevices(cameras)
      if (cameras.length === 0) {
        setState('none')
        setActiveId(null)
        return // devicechange starts it again when a camera is plugged in
      }
      setState((s) => (s === 'on' ? s : 'starting'))
      const chosen = cameras.find((c) => c.id && c.id === preferred) ?? cameras[0]
      const base = { width: { ideal: 640 }, height: { ideal: 480 }, frameRate: { ideal: 30 } }
      let stream: MediaStream
      try {
        stream = await md.getUserMedia({ video: chosen.id ? { ...base, deviceId: { exact: chosen.id } } : base, audio: false })
      } catch (e) {
        if (cancelled) return
        if (e instanceof DOMException && (e.name === 'OverconstrainedError' || e.name === 'NotFoundError')) {
          // Camera vanished in the meantime: take whichever is there
          stream = await md.getUserMedia({ video: base, audio: false })
        } else {
          throw e
        }
      }
      if (cancelled) {
        stream.getTracks().forEach((t) => t.stop())
        return
      }
      const track = stream.getVideoTracks()[0]
      // Unplugged or taken away by the system: start again (another camera or wait for it)
      track?.addEventListener('ended', () => {
        if (!cancelled) setAttempt((a) => a + 1)
      })
      streamRef.current = stream
      setActiveId(track?.getSettings().deviceId ?? chosen.id)
      if (videoRef.current) {
        videoRef.current.srcObject = stream
        void videoRef.current.play().catch(() => undefined)
      }
      setState('on')
      // Labels are only known after access was granted
      void listCameras().then((list) => !cancelled && setDevices(list))
    }
    start().catch((e: unknown) => {
      if (cancelled) return
      setState('error')
      setError(describe(e))
      retry = window.setTimeout(() => setAttempt((a) => a + 1), RETRY_MS)
    })
    return () => {
      cancelled = true
      window.clearTimeout(retry)
      streamRef.current?.getTracks().forEach((t) => t.stop())
      streamRef.current = null
      if (videoRef.current) videoRef.current.srcObject = null
    }
  }, [enabled, preferred, attempt])

  // Tell the backend whether the camera is on (also after reconnecting)
  useEffect(() => {
    if (connection === 'open') client.send({ type: 'camera', on: state === 'on' })
  }, [client, connection, state])

  // Send frames: next one as soon as the backend answered with "faces"
  useEffect(() => {
    if (state !== 'on' || connection !== 'open' || DEMO) return
    const canvas = document.createElement('canvas')
    const ctx = canvas.getContext('2d')
    let stopped = false
    let waiting: (() => void) | null = null
    let timer = 0
    let answered = 0
    let windowStart = performance.now()

    const off = client.onMessage((m) => {
      if (m.type !== 'faces') return
      answered++
      const now = performance.now()
      if (now - windowStart >= 1000) {
        setFps(Math.round((answered * 1000) / (now - windowStart)))
        answered = 0
        windowStart = now
      }
      waiting?.()
    })

    const loop = async () => {
      while (!stopped) {
        const started = performance.now()
        const video = videoRef.current
        if (ctx && video && video.readyState >= 2 && video.videoWidth > 0) {
          canvas.width = video.videoWidth
          canvas.height = video.videoHeight
          ctx.drawImage(video, 0, 0)
          const blob = await new Promise<Blob | null>((r) => canvas.toBlob(r, 'image/jpeg', 0.7))
          if (blob && !stopped) {
            const ack = new Promise<void>((resolve) => {
              waiting = resolve
              timer = window.setTimeout(resolve, ACK_TIMEOUT_MS)
            })
            client.sendBinary(BinaryFrameType.VIDEO_FRAME, await blob.arrayBuffer())
            await ack
            window.clearTimeout(timer)
            waiting = null
          }
        }
        const rest = MIN_FRAME_INTERVAL_MS - (performance.now() - started)
        if (rest > 0) await new Promise((r) => setTimeout(r, rest))
      }
    }
    void loop()
    return () => {
      stopped = true
      waiting?.()
      off()
    }
  }, [client, connection, state])

  const setEnabled = useCallback((value: boolean) => {
    localStorage.setItem(CAMERA_KEY, String(value))
    setEnabledState(value)
  }, [])

  /** Choose a camera (remembered; used again whenever it is connected). */
  const selectDevice = useCallback((id: string) => {
    localStorage.setItem(DEVICE_KEY, id)
    setPreferred(id)
  }, [])

  // The video element may appear after the stream started: attach afterwards.
  const attachVideo = useCallback((el: HTMLVideoElement | null) => {
    videoRef.current = el
    if (el && streamRef.current && el.srcObject !== streamRef.current) {
      el.srcObject = streamRef.current
      void el.play().catch(() => undefined)
    }
  }, [])

  return { attachVideo, enabled, setEnabled, state, error, fps, devices, activeId, selectDevice }
}
