import { useEffect, useRef } from 'react'
import { levels } from '../audio/levels'
import type { Activity } from '../ws/protocol'

export type CoreMode = Activity | 'BOOT' | 'OFFLINE'

interface Props {
  mode: CoreMode
  /** Wohin die Augen schauen (-1..1, Bildschirmkoordinaten), z. B. zur erkannten Person; null = umherschauen */
  gaze: { x: number; y: number } | null
  /** Fortschritt beim Hochfahren (0..1) */
  progress?: number
}

// Farben je Zustand: [Hauptfarbe, Zweitfarbe] als RGB
const PALETTE: Record<CoreMode, [number[], number[]]> = {
  IDLE: [[96, 165, 250], [167, 139, 250]],
  LISTENING: [[34, 211, 238], [96, 165, 250]],
  THINKING: [[192, 132, 252], [236, 72, 153]],
  SPEAKING: [[56, 189, 248], [168, 85, 247]],
  BOOT: [[99, 102, 241], [56, 189, 248]],
  OFFLINE: [[100, 116, 139], [71, 85, 105]]
}

const POINTS = 560

/** Gleichmäßig verteilte Punkte auf einer Kugel (Fibonacci-Spirale). */
function spherePoints(n: number): Float32Array {
  const out = new Float32Array(n * 3)
  const golden = Math.PI * (3 - Math.sqrt(5))
  for (let i = 0; i < n; i++) {
    const y = 1 - (i / (n - 1)) * 2
    const r = Math.sqrt(1 - y * y)
    const theta = golden * i
    out[i * 3] = Math.cos(theta) * r
    out[i * 3 + 1] = y
    out[i * 3 + 2] = Math.sin(theta) * r
  }
  return out
}

const lerp = (a: number, b: number, t: number) => a + (b - a) * t
const rgba = (c: number[], a: number) => `rgba(${c[0] | 0},${c[1] | 0},${c[2] | 0},${a})`

/**
 * Die Visualisierung der KI: eine rotierende Punktwolke als "Kopf" mit Augen und einem Mund,
 * HUD-Ringen und Lichtern. Reagiert auf den Zustand (Zuhören, Denken, Sprechen), auf den
 * Mikrofon- und Sprachpegel und schaut zur erkannten Person.
 */
export function AiCore({ mode, gaze, progress = 1 }: Props) {
  const canvasRef = useRef<HTMLCanvasElement>(null)
  const modeRef = useRef(mode)
  const gazeRef = useRef(gaze)
  const progressRef = useRef(progress)
  modeRef.current = mode
  gazeRef.current = gaze
  progressRef.current = progress

  useEffect(() => {
    const canvas = canvasRef.current
    if (!canvas) return
    const ctx = canvas.getContext('2d')
    if (!ctx) return
    const points = spherePoints(POINTS)
    const seeds = Float32Array.from({ length: POINTS }, () => Math.random() * Math.PI * 2)

    // Geglättete Animationswerte
    const s = {
      energy: 0.2,
      speed: 0.25,
      c1: [...PALETTE.IDLE[0]],
      c2: [...PALETTE.IDLE[1]],
      eyeX: 0,
      eyeY: 0,
      mouth: 0,
      mic: 0,
      thinking: 0,
      listening: 0,
      assemble: 0,
      rotY: 0,
      ringA: 0,
      ringB: 0,
      ringC: 0
    }
    let nextBlink = performance.now() + 2500
    let blinkStart = -1
    let wander = { x: 0, y: 0, until: 0 }
    let glitchUntil = 0
    let nextGlitch = performance.now() + 9000
    let last = performance.now()
    let raf = 0

    const resize = () => {
      const dpr = Math.min(window.devicePixelRatio || 1, 2)
      const rect = canvas.getBoundingClientRect()
      canvas.width = Math.max(1, Math.round(rect.width * dpr))
      canvas.height = Math.max(1, Math.round(rect.height * dpr))
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0)
    }
    const observer = new ResizeObserver(resize)
    observer.observe(canvas)
    resize()

    const frame = (now: number) => {
      raf = requestAnimationFrame(frame)
      const dt = Math.min(0.05, (now - last) / 1000)
      last = now
      const t = now / 1000
      const m = modeRef.current
      const w = canvas.clientWidth
      const h = canvas.clientHeight
      const cx = w / 2
      const cy = h / 2
      const R = Math.min(w, h) * 0.3

      // --- Zielwerte je Zustand, weich angenähert ---
      const speaker = levels.speaker()
      s.mic = lerp(s.mic, levels.mic, 0.3)
      s.mouth = lerp(s.mouth, speaker, 0.35)
      const target = {
        IDLE: { energy: 0.15, speed: 0.18 },
        LISTENING: { energy: 0.35 + s.mic * 1.2, speed: 0.3 },
        THINKING: { energy: 0.55, speed: 0.9 },
        SPEAKING: { energy: 0.3 + s.mouth * 1.4, speed: 0.35 },
        BOOT: { energy: 0.4, speed: 0.6 },
        OFFLINE: { energy: 0.05, speed: 0.06 }
      }[m]
      const k = 1 - Math.pow(0.02, dt)
      s.energy = lerp(s.energy, target.energy, k * 2)
      s.speed = lerp(s.speed, target.speed, k)
      s.thinking = lerp(s.thinking, m === 'THINKING' ? 1 : 0, k * 1.5)
      s.listening = lerp(s.listening, m === 'LISTENING' ? 1 : 0, k * 1.5)
      s.assemble = lerp(s.assemble, m === 'BOOT' ? progressRef.current : 1, k)
      for (let i = 0; i < 3; i++) {
        s.c1[i] = lerp(s.c1[i], PALETTE[m][0][i], k)
        s.c2[i] = lerp(s.c2[i], PALETTE[m][1][i], k)
      }
      s.rotY += dt * s.speed
      s.ringA += dt * (0.25 + s.speed * 0.8)
      s.ringB -= dt * (0.15 + s.speed * 0.5)
      s.ringC += dt * (0.4 + s.thinking * 2.5)

      // Blickrichtung: zur Person oder ab und zu umherschauen
      const g = gazeRef.current
      let gx: number
      let gy: number
      if (g) {
        gx = g.x
        gy = g.y
      } else {
        if (now > wander.until) {
          const look = Math.random() < 0.55
          wander = { x: look ? (Math.random() * 2 - 1) * 0.8 : 0, y: look ? (Math.random() * 2 - 1) * 0.4 : 0, until: now + 1500 + Math.random() * 3500 }
        }
        gx = wander.x
        gy = wander.y
      }
      if (s.thinking > 0.5) {
        gx = Math.sin(t * 2.2) * 0.7 // "überlegt": Blick wandert hin und her, leicht nach oben
        gy = -0.5
      }
      s.eyeX = lerp(s.eyeX, gx, k * 1.2)
      s.eyeY = lerp(s.eyeY, gy, k * 1.2)

      // Blinzeln (manchmal doppelt)
      if (now > nextBlink && blinkStart < 0) blinkStart = now
      let blink = 1
      if (blinkStart >= 0) {
        const p = (now - blinkStart) / 160
        if (p >= 1) {
          blinkStart = -1
          nextBlink = now + (Math.random() < 0.2 ? 220 : 2200 + Math.random() * 4500)
        } else {
          blink = Math.abs(1 - 2 * p)
        }
      }
      if (now > nextGlitch && m === 'IDLE') {
        glitchUntil = now + 140
        nextGlitch = now + 7000 + Math.random() * 9000
      }
      const glitch = now < glitchUntil

      ctx.clearRect(0, 0, w, h)

      // --- Glühen im Hintergrund ---
      const glow = ctx.createRadialGradient(cx, cy, R * 0.2, cx, cy, R * 2.1)
      glow.addColorStop(0, rgba(s.c2, 0.22 + s.energy * 0.15))
      glow.addColorStop(0.45, rgba(s.c1, 0.07))
      glow.addColorStop(1, 'rgba(0,0,0,0)')
      ctx.fillStyle = glow
      ctx.fillRect(0, 0, w, h)

      ctx.save()
      ctx.globalCompositeOperation = 'lighter'

      // --- HUD-Ringe ---
      const ring = (radius: number, rot: number, color: string, width: number, dash: number[], tilt = 1) => {
        ctx.save()
        ctx.translate(cx, cy)
        ctx.scale(1, tilt)
        ctx.rotate(rot)
        ctx.strokeStyle = color
        ctx.lineWidth = width
        ctx.setLineDash(dash)
        ctx.beginPath()
        ctx.arc(0, 0, radius, 0, Math.PI * 2)
        ctx.stroke()
        ctx.restore()
      }
      ring(R * 1.42, s.ringA, rgba(s.c1, 0.35), 1.2, [R * 0.5, R * 0.18, R * 0.05, R * 0.18])
      ring(R * 1.58, s.ringB, rgba(s.c2, 0.25), 1, [2, 9])
      ring(R * 1.3, s.ringC, rgba(s.c2, 0.15 + s.thinking * 0.5), 2, [R * 0.9, R * 1.6])
      // Skalenstriche außen, ein Bereich leuchtet und wandert
      ctx.save()
      ctx.translate(cx, cy)
      for (let i = 0; i < 72; i++) {
        const a = (i / 72) * Math.PI * 2
        const hot = Math.max(0, Math.cos(a - s.ringA * 1.7))
        const len = i % 6 === 0 ? 10 : 5
        ctx.strokeStyle = rgba(i % 6 === 0 ? s.c2 : s.c1, 0.12 + hot * hot * 0.6)
        ctx.lineWidth = 1.3
        ctx.beginPath()
        ctx.moveTo(Math.cos(a) * R * 1.72, Math.sin(a) * R * 1.72)
        ctx.lineTo(Math.cos(a) * (R * 1.72 + len), Math.sin(a) * (R * 1.72 + len))
        ctx.stroke()
      }
      ctx.restore()

      // --- Punktwolke ---
      const cosY = Math.cos(s.rotY)
      const sinY = Math.sin(s.rotY)
      const tiltX = 0.35 + Math.sin(t * 0.3) * 0.08
      const cosX = Math.cos(tiltX)
      const sinX = Math.sin(tiltX)
      const breathe = 1 + Math.sin(t * 1.4) * 0.025
      for (let i = 0; i < POINTS; i++) {
        let x = points[i * 3]
        let y = points[i * 3 + 1]
        let z = points[i * 3 + 2]
        // Denken: Breitengrade drehen unterschiedlich schnell (Wirbel)
        if (s.thinking > 0.01) {
          const swirl = s.thinking * y * Math.sin(t * 1.5) * 1.2
          const cs = Math.cos(swirl)
          const sn = Math.sin(swirl)
          const nx = x * cs - z * sn
          z = x * sn + z * cs
          x = nx
        }
        // Verformung: Rauschen + Zuhören (Wellen von unten) + Pegel
        const seed = seeds[i]
        let disp = Math.sin(t * 2 + seed) * 0.03 * (0.5 + s.energy)
        disp += s.listening * Math.sin(y * 8 - t * 6) * 0.05 * (0.4 + s.mic * 2)
        disp += s.mouth * Math.sin(seed * 3 + t * 18) * 0.06
        const r = R * breathe * (1 + disp) * s.assemble
        // Drehung um Y, dann Neigung um X
        const rx = x * cosY - z * sinY
        const rz = x * sinY + z * cosY
        const ry = y * cosX - rz * sinX
        const rz2 = y * sinX + rz * cosX
        const persp = 2.6 / (2.6 + rz2)
        const px = cx + rx * r * persp + (glitch && Math.abs(ry) < 0.2 ? 14 : 0)
        const py = cy + ry * r * persp
        const depth = (1 - rz2) / 2 // 0 hinten .. 1 vorne
        const twinkle = 0.6 + 0.4 * Math.sin(t * 3 + seed * 7)
        const alpha = (0.22 + depth * 0.78) * twinkle * (0.5 + s.assemble * 0.5)
        const size = (0.9 + depth * 2) * persp
        ctx.fillStyle = rgba(depth > 0.55 ? s.c1 : s.c2, alpha)
        ctx.fillRect(px - size / 2, py - size / 2, size, size)
      }
      ctx.restore()

      // --- Gesicht: Augen und Mund ---
      if (s.assemble > 0.6 && m !== 'OFFLINE') {
        const faceAlpha = Math.min(1, (s.assemble - 0.6) / 0.4)
        const ex = s.eyeX * R * 0.12
        const ey = s.eyeY * R * 0.08
        const eyeW = R * (0.2 + s.listening * 0.03)
        const eyeH = R * 0.11 * (1 + s.listening * 0.25) * blink
        ctx.save()
        ctx.shadowColor = rgba(s.c1, 0.9)
        ctx.shadowBlur = 18
        ctx.fillStyle = rgba(s.c1, 0.9 * faceAlpha)
        ctx.strokeStyle = rgba(s.c1, 0.95 * faceAlpha)
        for (const side of [-1, 1]) {
          const x = cx + side * R * 0.3 + ex
          const y = cy - R * 0.1 + ey
          if (s.thinking > 0.5) {
            // Denken: Augen als Bögen ( ^ ^ )
            ctx.lineWidth = 3
            ctx.beginPath()
            ctx.arc(x, y + eyeW * 0.25, eyeW * 0.45, Math.PI * 1.15, Math.PI * 1.85)
            ctx.stroke()
          } else {
            const hh = Math.max(1.5, eyeH)
            ctx.beginPath()
            ctx.roundRect(x - eyeW / 2, y - hh / 2, eyeW, hh, hh / 2)
            ctx.fill()
          }
        }
        // Mund: Wellenform, schlägt mit der Stimme aus
        const mouthY = cy + R * 0.3 + ey * 0.5
        const mouthW = R * 0.5
        ctx.lineWidth = 2.2
        ctx.shadowBlur = 14
        ctx.strokeStyle = rgba(s.c2, 0.9 * faceAlpha)
        ctx.beginPath()
        const amp = R * (0.012 + s.mouth * 0.16 + s.listening * s.mic * 0.05)
        for (let i = 0; i <= 48; i++) {
          const u = i / 48
          const env = Math.sin(u * Math.PI) // an den Enden ruhig
          const wave = Math.sin(u * 14 + t * 14) * 0.6 + Math.sin(u * 31 - t * 9) * 0.4
          const x = cx - mouthW / 2 + u * mouthW + ex * 0.5
          const y = mouthY + wave * amp * env
          if (i === 0) ctx.moveTo(x, y)
          else ctx.lineTo(x, y)
        }
        ctx.stroke()
        ctx.restore()
      }

      // --- Abtastlinie, die langsam über den Kopf läuft (nur innerhalb des Kopfes) ---
      const scanY = cy - R * 1.1 + ((t * 0.22) % 1) * R * 2.2
      ctx.save()
      ctx.beginPath()
      ctx.arc(cx, cy, R * 1.08, 0, Math.PI * 2)
      ctx.clip()
      const band = ctx.createLinearGradient(0, scanY - R * 0.25, 0, scanY)
      band.addColorStop(0, 'rgba(0,0,0,0)')
      band.addColorStop(1, rgba(s.c1, 0.1))
      ctx.fillStyle = band
      ctx.fillRect(cx - R * 1.2, scanY - R * 0.25, R * 2.4, R * 0.25)
      ctx.fillStyle = rgba(s.c1, 0.35)
      ctx.fillRect(cx - R * 1.2, scanY, R * 2.4, 1)
      ctx.restore()
    }
    raf = requestAnimationFrame(frame)
    return () => {
      cancelAnimationFrame(raf)
      observer.disconnect()
    }
  }, [])

  return <canvas ref={canvasRef} className="ai-core" />
}
