import { useCallback, useEffect, useRef, useState } from 'react'
import type { BackendClient, ConnectionState } from '../ws/BackendClient'
import { BinaryFrameType } from '../ws/protocol'

/** Fastest frame rate sent to the backend (it only ever processes the newest frame). */
const MIN_FRAME_INTERVAL_MS = 66
/** If the backend does not answer (e.g. face recognition still loading), send again after this. */
const ACK_TIMEOUT_MS = 500
const CAMERA_KEY = 'officecompanion.camera'

export type CameraState = 'off' | 'starting' | 'on' | 'error'

/**
 * Camera: shows the live image and sends JPEG frames to the local backend – as fast as the backend
 * analyses them (next frame as soon as the previous result arrived), at most ~15 per second.
 * Frames are never stored – neither here nor in the backend.
 */
export function useCamera(client: BackendClient, connection: ConnectionState) {
  const videoRef = useRef<HTMLVideoElement | null>(null)
  const streamRef = useRef<MediaStream | null>(null)
  const [enabled, setEnabledState] = useState(() => localStorage.getItem(CAMERA_KEY) !== 'false')
  const [state, setState] = useState<CameraState>('off')
  const [error, setError] = useState<string | null>(null)
  const [fps, setFps] = useState(0)

  // Start/stop camera
  useEffect(() => {
    let cancelled = false
    if (!enabled) {
      setState('off')
      return
    }
    setState('starting')
    setError(null)
    navigator.mediaDevices
      .getUserMedia({ video: { width: { ideal: 640 }, height: { ideal: 480 }, frameRate: { ideal: 30 } }, audio: false })
      .then((stream) => {
        if (cancelled) {
          stream.getTracks().forEach((t) => t.stop())
          return
        }
        streamRef.current = stream
        if (videoRef.current) {
          videoRef.current.srcObject = stream
          void videoRef.current.play()
        }
        setState('on')
      })
      .catch((e: unknown) => {
        if (cancelled) return
        setState('error')
        setError(e instanceof Error ? `${e.name}: ${e.message}` : String(e))
      })
    return () => {
      cancelled = true
      streamRef.current?.getTracks().forEach((t) => t.stop())
      streamRef.current = null
      if (videoRef.current) videoRef.current.srcObject = null
    }
  }, [enabled])

  // Tell the backend whether the camera is on (also after reconnecting)
  useEffect(() => {
    if (connection === 'open') client.send({ type: 'camera', on: state === 'on' })
  }, [client, connection, state])

  // Send frames: next one as soon as the backend answered with "faces"
  useEffect(() => {
    if (state !== 'on' || connection !== 'open') return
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

  // The video element may appear after the stream started: attach afterwards.
  const attachVideo = useCallback((el: HTMLVideoElement | null) => {
    videoRef.current = el
    if (el && streamRef.current && el.srcObject !== streamRef.current) {
      el.srcObject = streamRef.current
      void el.play()
    }
  }, [])

  return { attachVideo, enabled, setEnabled, state, error, fps }
}

