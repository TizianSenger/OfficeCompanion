import { useEffect, useRef } from 'react'
import { levels } from '../audio/levels'
import type { Activity } from '../ws/protocol'

export type CoreMode = Activity | 'BOOT' | 'OFFLINE'

interface Props {
  mode: CoreMode
  /** Richtung zur erkannten Person (-1..1, Bildschirmkoordinaten); null = frei drehen */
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

const POINTS = 420
const RING_BARS = 96
const ORBITERS = 36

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

/** Verbindungen zwischen benachbarten Punkten (das "neuronale Netz"). */
function neighbourLinks(p: Float32Array, n: number, perPoint: number, maxDist: number): Uint16Array {
  const links: number[] = []
  for (let i = 0; i < n; i++) {
    const d: [number, number][] = []
    for (let j = i + 1; j < n; j++) {
      const dx = p[i * 3] - p[j * 3]
      const dy = p[i * 3 + 1] - p[j * 3 + 1]
      const dz = p[i * 3 + 2] - p[j * 3 + 2]
      const dist = dx * dx + dy * dy + dz * dz
      if (dist < maxDist * maxDist) d.push([dist, j])
    }
    d.sort((a, b) => a[0] - b[0])
    for (const [, j] of d.slice(0, perPoint)) links.push(i, j)
  }
  return Uint16Array.from(links)
}

const lerp = (a: number, b: number, t: number) => a + (b - a) * t
const rgba = (c: number[], a: number) => `rgba(${c[0] | 0},${c[1] | 0},${c[2] | 0},${a})`

/**
 * Die Visualisierung der KI: eine rotierende Kugel als neuronales Netz mit Lichtimpulsen, einem
 * Kern, einem Audio-Ring und HUD-Ringen. Reagiert auf den Zustand (Zuhören, Denken, Sprechen), auf
 * Mikrofon- und Sprachpegel und dreht sich zur erkannten Person.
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
    const ctx = canvas?.getContext('2d')
    if (!canvas || !ctx) return
    const points = spherePoints(POINTS)
    const links = neighbourLinks(points, POINTS, 3, 0.2)
    const seeds = Float32Array.from({ length: POINTS }, () => Math.random() * Math.PI * 2)
    const projected = new Float32Array(POINTS * 3) // x, y, Tiefe
    const ring = new Float32Array(RING_BARS)
    // Lichtimpulse, die über die Verbindungen laufen
    const pulses = Array.from({ length: 26 }, () => ({ link: (Math.random() * (links.length / 2)) | 0, t: Math.random() }))
    const orbiters = Array.from({ length: ORBITERS }, (_, i) => ({
      angle: (i / ORBITERS) * Math.PI * 2,
      radius: 1.12 + Math.random() * 0.35,
      tilt: (Math.random() - 0.5) * 1.4,
      speed: 0.6 + Math.random() * 1.2
    }))

    const s = {
      energy: 0.2,
      speed: 0.25,
      c1: [...PALETTE.IDLE[0]],
      c2: [...PALETTE.IDLE[1]],
      voice: 0,
      mic: 0,
      thinking: 0,
      listening: 0,
      speaking: 0,
      assemble: 0,
      rotY: 0,
      lookX: 0,
      lookY: 0,
      ringA: 0,
      ringB: 0,
      ringC: 0
    }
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
      const R = Math.min(w, h) * 0.28

      // --- Zielwerte je Zustand, weich angenähert ---
      s.voice = lerp(s.voice, levels.speaker(), 0.35)
      s.mic = lerp(s.mic, levels.mic, 0.3)
      const target = {
        IDLE: { energy: 0.15, speed: 0.16 },
        LISTENING: { energy: 0.35 + s.mic * 1.2, speed: 0.25 },
        THINKING: { energy: 0.6, speed: 0.85 },
        SPEAKING: { energy: 0.3 + s.voice * 1.4, speed: 0.32 },
        BOOT: { energy: 0.4, speed: 0.6 },
        OFFLINE: { energy: 0.05, speed: 0.05 }
      }[m]
      const k = 1 - Math.pow(0.02, dt)
      s.energy = lerp(s.energy, target.energy, k * 2)
      s.speed = lerp(s.speed, target.speed, k)
      s.thinking = lerp(s.thinking, m === 'THINKING' ? 1 : 0, k * 1.5)
      s.listening = lerp(s.listening, m === 'LISTENING' ? 1 : 0, k * 1.5)
      s.speaking = lerp(s.speaking, m === 'SPEAKING' ? 1 : 0, k * 1.5)
      s.assemble = lerp(s.assemble, m === 'BOOT' ? progressRef.current : 1, k)
      for (let i = 0; i < 3; i++) {
        s.c1[i] = lerp(s.c1[i], PALETTE[m][0][i], k)
        s.c2[i] = lerp(s.c2[i], PALETTE[m][1][i], k)
      }
      s.rotY += dt * s.speed
      s.ringA += dt * (0.25 + s.speed * 0.8)
      s.ringB -= dt * (0.15 + s.speed * 0.5)
      s.ringC += dt * (0.4 + s.thinking * 2.5)
      // Zur Person drehen (sonst langsam frei)
      const g = gazeRef.current
      s.lookX = lerp(s.lookX, g ? g.x * 0.6 : 0, k * 0.8)
      s.lookY = lerp(s.lookY, g ? g.y * 0.35 : 0, k * 0.8)

      ctx.clearRect(0, 0, w, h)

      // --- Hintergrund-Glühen ---
      const glow = ctx.createRadialGradient(cx, cy, R * 0.1, cx, cy, R * 2.2)
      glow.addColorStop(0, rgba(s.c2, 0.24 + s.energy * 0.18))
      glow.addColorStop(0.45, rgba(s.c1, 0.07))
      glow.addColorStop(1, 'rgba(0,0,0,0)')
      ctx.fillStyle = glow
      ctx.fillRect(0, 0, w, h)

      ctx.save()
      ctx.globalCompositeOperation = 'lighter'

      // --- HUD-Ringe ---
      const ringStroke = (radius: number, rot: number, color: string, width: number, dash: number[]) => {
        ctx.save()
        ctx.translate(cx, cy)
        ctx.rotate(rot)
        ctx.strokeStyle = color
        ctx.lineWidth = width
        ctx.setLineDash(dash)
        ctx.beginPath()
        ctx.arc(0, 0, radius, 0, Math.PI * 2)
        ctx.stroke()
        ctx.restore()
      }
      ringStroke(R * 1.62, s.ringA, rgba(s.c1, 0.3), 1.2, [R * 0.5, R * 0.18, R * 0.05, R * 0.18])
      ringStroke(R * 1.78, s.ringB, rgba(s.c2, 0.22), 1, [2, 9])
      ringStroke(R * 1.5, s.ringC, rgba(s.c2, 0.12 + s.thinking * 0.5), 2, [R * 0.9, R * 1.6])
      ctx.save()
      ctx.translate(cx, cy)
      for (let i = 0; i < 72; i++) {
        const a = (i / 72) * Math.PI * 2
        const hot = Math.max(0, Math.cos(a - s.ringA * 1.7))
        const len = i % 6 === 0 ? 10 : 5
        ctx.strokeStyle = rgba(i % 6 === 0 ? s.c2 : s.c1, 0.1 + hot * hot * 0.55)
        ctx.lineWidth = 1.3
        ctx.beginPath()
        ctx.moveTo(Math.cos(a) * R * 1.92, Math.sin(a) * R * 1.92)
        ctx.lineTo(Math.cos(a) * (R * 1.92 + len), Math.sin(a) * (R * 1.92 + len))
        ctx.stroke()
      }
      ctx.restore()

      // --- Audio-Ring: Balken, die mit Stimme/Mikrofon ausschlagen ---
      const level = Math.max(s.voice * s.speaking, s.mic * s.listening * 0.8)
      for (let i = 0; i < RING_BARS; i++) {
        const a = (i / RING_BARS) * Math.PI * 2
        const wave = Math.abs(Math.sin(i * 0.9 + t * 7)) * 0.6 + Math.abs(Math.sin(i * 0.37 - t * 4.3)) * 0.4
        const targetLen = 2 + level * R * 0.42 * wave + s.thinking * 4 * Math.abs(Math.sin(a * 3 + t * 5))
        ring[i] = lerp(ring[i], targetLen, 0.35)
        const r0 = R * 1.28
        ctx.strokeStyle = rgba(i % 2 ? s.c1 : s.c2, 0.25 + Math.min(0.6, ring[i] / (R * 0.3)))
        ctx.lineWidth = 2
        ctx.beginPath()
        ctx.moveTo(cx + Math.cos(a) * r0, cy + Math.sin(a) * r0)
        ctx.lineTo(cx + Math.cos(a) * (r0 + ring[i]), cy + Math.sin(a) * (r0 + ring[i]))
        ctx.stroke()
      }

      // --- Kugel projizieren ---
      const rotY = s.rotY + s.lookX
      const cosY = Math.cos(rotY)
      const sinY = Math.sin(rotY)
      const tiltX = 0.3 + Math.sin(t * 0.3) * 0.08 + s.lookY
      const cosX = Math.cos(tiltX)
      const sinX = Math.sin(tiltX)
      const breathe = 1 + Math.sin(t * 1.4) * 0.025
      for (let i = 0; i < POINTS; i++) {
        let x = points[i * 3]
        const y = points[i * 3 + 1]
        let z = points[i * 3 + 2]
        if (s.thinking > 0.01) {
          const swirl = s.thinking * y * Math.sin(t * 1.5) * 1.2
          const cs = Math.cos(swirl)
          const sn = Math.sin(swirl)
          const nx = x * cs - z * sn
          z = x * sn + z * cs
          x = nx
        }
        const seed = seeds[i]
        let disp = Math.sin(t * 2 + seed) * 0.03 * (0.5 + s.energy)
        disp += s.listening * Math.sin(y * 8 - t * 6) * 0.05 * (0.4 + s.mic * 2)
        disp += s.speaking * s.voice * Math.sin(seed * 3 + t * 18) * 0.07
        const r = R * breathe * (1 + disp) * s.assemble
        const rx = x * cosY - z * sinY
        const rz = x * sinY + z * cosY
        const ry = y * cosX - rz * sinX
        const rz2 = y * sinX + rz * cosX
        const persp = 2.6 / (2.6 + rz2)
        projected[i * 3] = cx + rx * r * persp
        projected[i * 3 + 1] = cy + ry * r * persp
        projected[i * 3 + 2] = (1 - rz2) / 2 // 0 hinten .. 1 vorne
      }

      // --- Netz: Verbindungen (vorne heller) ---
      ctx.lineWidth = 0.8
      for (let l = 0; l < links.length; l += 2) {
        const a = links[l]
        const b = links[l + 1]
        const depth = (projected[a * 3 + 2] + projected[b * 3 + 2]) / 2
        if (depth < 0.3) continue
        ctx.strokeStyle = rgba(depth > 0.6 ? s.c1 : s.c2, (depth - 0.3) * 0.32 * (0.6 + s.energy) * s.assemble)
        ctx.beginPath()
        ctx.moveTo(projected[a * 3], projected[a * 3 + 1])
        ctx.lineTo(projected[b * 3], projected[b * 3 + 1])
        ctx.stroke()
      }

      // --- Lichtimpulse auf den Verbindungen ---
      const pulseSpeed = 0.6 + s.energy * 2.2
      for (const p of pulses) {
        p.t += dt * pulseSpeed
        if (p.t >= 1) {
          p.t = 0
          // weiter zu einer Verbindung, die am Endpunkt beginnt (Impuls wandert durchs Netz)
          const end = links[p.link * 2 + 1]
          const next: number[] = []
          for (let l = 0; l < links.length; l += 2) if (links[l] === end) next.push(l / 2)
          p.link = next.length ? next[(Math.random() * next.length) | 0] : (Math.random() * (links.length / 2)) | 0
        }
        const a = links[p.link * 2]
        const b = links[p.link * 2 + 1]
        const depth = (projected[a * 3 + 2] + projected[b * 3 + 2]) / 2
        if (depth < 0.35) continue
        const px = lerp(projected[a * 3], projected[b * 3], p.t)
        const py = lerp(projected[a * 3 + 1], projected[b * 3 + 1], p.t)
        const glowR = 6 + s.energy * 6
        const pg = ctx.createRadialGradient(px, py, 0, px, py, glowR)
        pg.addColorStop(0, rgba([255, 255, 255], 0.9 * depth))
        pg.addColorStop(0.3, rgba(s.c1, 0.5 * depth))
        pg.addColorStop(1, 'rgba(0,0,0,0)')
        ctx.fillStyle = pg
        ctx.fillRect(px - glowR, py - glowR, glowR * 2, glowR * 2)
      }

      // --- Knoten ---
      for (let i = 0; i < POINTS; i++) {
        const depth = projected[i * 3 + 2]
        const twinkle = 0.6 + 0.4 * Math.sin(t * 3 + seeds[i] * 7)
        const alpha = (0.18 + depth * 0.8) * twinkle * (0.5 + s.assemble * 0.5)
        const size = 0.8 + depth * 2
        ctx.fillStyle = rgba(depth > 0.55 ? s.c1 : s.c2, alpha)
        ctx.fillRect(projected[i * 3] - size / 2, projected[i * 3 + 1] - size / 2, size, size)
      }

      // --- Kern: pulsiert mit Stimme/Energie ---
      const coreR = R * (0.22 + s.energy * 0.12 + s.voice * s.speaking * 0.18)
      const core = ctx.createRadialGradient(cx, cy, 0, cx, cy, coreR * 2.4)
      core.addColorStop(0, rgba([255, 255, 255], 0.55 * s.assemble))
      core.addColorStop(0.15, rgba(s.c1, 0.45 * s.assemble))
      core.addColorStop(0.5, rgba(s.c2, 0.15 * s.assemble))
      core.addColorStop(1, 'rgba(0,0,0,0)')
      ctx.fillStyle = core
      ctx.beginPath()
      ctx.arc(cx, cy, coreR * 2.4, 0, Math.PI * 2)
      ctx.fill()

      // --- Partikel auf Umlaufbahnen (beim Denken schnell und hell) ---
      const orbitAlpha = 0.15 + s.thinking * 0.75
      for (const o of orbiters) {
        o.angle += dt * o.speed * (0.3 + s.thinking * 2.2)
        const ox = Math.cos(o.angle) * R * o.radius
        const oyFlat = Math.sin(o.angle) * R * o.radius
        const oy = oyFlat * Math.cos(o.tilt)
        const oz = oyFlat * Math.sin(o.tilt)
        const depth = 0.5 + oz / (R * 3)
        const size = 1.2 + depth * 1.6
        ctx.fillStyle = rgba(s.c2, orbitAlpha * depth)
        ctx.beginPath()
        ctx.arc(cx + ox, cy + oy, size, 0, Math.PI * 2)
        ctx.fill()
      }
      ctx.restore()

      // --- Abtastlinie innerhalb der Kugel ---
      const scanY = cy - R * 1.1 + ((t * 0.22) % 1) * R * 2.2
      ctx.save()
      ctx.beginPath()
      ctx.arc(cx, cy, R * 1.08, 0, Math.PI * 2)
      ctx.clip()
      const band = ctx.createLinearGradient(0, scanY - R * 0.25, 0, scanY)
      band.addColorStop(0, 'rgba(0,0,0,0)')
      band.addColorStop(1, rgba(s.c1, 0.09))
      ctx.fillStyle = band
      ctx.fillRect(cx - R * 1.2, scanY - R * 0.25, R * 2.4, R * 0.25)
      ctx.fillStyle = rgba(s.c1, 0.3)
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
