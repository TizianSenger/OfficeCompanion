import { useCallback, useEffect, useRef, useState } from 'react'
import type { BackendClient, ConnectionState } from '../ws/BackendClient'
import { BinaryFrameType } from '../ws/protocol'

const FRAME_INTERVAL_MS = 500
const CAMERA_KEY = 'officecompanion.camera'

export type CameraState = 'off' | 'starting' | 'on' | 'error'

/**
 * Kamera: zeigt das Live-Bild und schickt alle 500 ms ein JPEG ans lokale Backend.
 * Bilder werden nirgends gespeichert – weder hier noch im Backend.
 */
export function useCamera(client: BackendClient, connection: ConnectionState) {
  const videoRef = useRef<HTMLVideoElement | null>(null)
  const streamRef = useRef<MediaStream | null>(null)
  const [enabled, setEnabledState] = useState(() => localStorage.getItem(CAMERA_KEY) !== 'false')
  const [state, setState] = useState<CameraState>('off')
  const [error, setError] = useState<string | null>(null)

  // Kamera starten/stoppen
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

  // Backend über Kamera an/aus informieren (auch nach Wiederverbinden)
  useEffect(() => {
    if (connection === 'open') client.send({ type: 'camera', on: state === 'on' })
  }, [client, connection, state])

  // Bilder schicken
  useEffect(() => {
    if (state !== 'on' || connection !== 'open') return
    const canvas = document.createElement('canvas')
    const ctx = canvas.getContext('2d')
    let busy = false
    const timer = window.setInterval(() => {
      const video = videoRef.current
      if (busy || !ctx || !video || video.readyState < 2 || video.videoWidth === 0) return
      busy = true
      canvas.width = video.videoWidth
      canvas.height = video.videoHeight
      ctx.drawImage(video, 0, 0)
      canvas.toBlob(
        (blob) => {
          if (!blob) {
            busy = false
            return
          }
          void blob.arrayBuffer().then((buf) => {
            client.sendBinary(BinaryFrameType.VIDEO_FRAME, buf)
            busy = false
          })
        },
        'image/jpeg',
        0.75
      )
    }, FRAME_INTERVAL_MS)
    return () => window.clearInterval(timer)
  }, [client, connection, state])

  const setEnabled = useCallback((value: boolean) => {
    localStorage.setItem(CAMERA_KEY, String(value))
    setEnabledState(value)
  }, [])

  // Das Video-Element kann nach dem Start erst erscheinen: Stream nachträglich zuweisen.
  const attachVideo = useCallback((el: HTMLVideoElement | null) => {
    videoRef.current = el
    if (el && streamRef.current && el.srcObject !== streamRef.current) {
      el.srcObject = streamRef.current
      void el.play()
    }
  }, [])

  return { attachVideo, enabled, setEnabled, state, error }
}
