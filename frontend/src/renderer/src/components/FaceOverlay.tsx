import { useEffect, useRef } from 'react'
import type { FaceBox } from '../ws/protocol'

interface Animated {
  x: number
  y: number
  w: number
  h: number
  lm: number[]
  alpha: number
  target: FaceBox
  seen: number
}

const lerp = (a: number, b: number, t: number) => a + (b - a) * t

/**
 * HUD über dem Kamerabild: Rahmen, 5 Landmarken (Augen, Nase, Mundwinkel) mit Verbindungslinien,
 * Beschriftung. Zwischen den Auswertungen wird weich interpoliert (60 fps), damit nichts springt.
 * Das Video ist gespiegelt dargestellt – daher werden alle x-Koordinaten gespiegelt.
 */
export function FaceOverlay({ faces }: { faces: FaceBox[] }) {
  const canvasRef = useRef<HTMLCanvasElement>(null)
  const facesRef = useRef(faces)
  facesRef.current = faces

  useEffect(() => {
    const canvas = canvasRef.current
    const ctx = canvas?.getContext('2d')
    if (!canvas || !ctx) return
    const tracks = new Map<number, Animated>()
    let last = performance.now()
    let raf = 0

    const frame = (now: number) => {
      raf = requestAnimationFrame(frame)
      const dt = Math.min(0.1, (now - last) / 1000)
      last = now
      const dpr = Math.min(window.devicePixelRatio || 1, 2)
      const W = canvas.clientWidth
      const H = canvas.clientHeight
      if (canvas.width !== Math.round(W * dpr) || canvas.height !== Math.round(H * dpr)) {
        canvas.width = Math.round(W * dpr)
        canvas.height = Math.round(H * dpr)
      }
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0)
      ctx.clearRect(0, 0, W, H)

      // Ziele aktualisieren
      const current = facesRef.current
      for (const f of current) {
        const t = tracks.get(f.track)
        const lm = f.landmarks ?? []
        if (!t) {
          tracks.set(f.track, { x: f.x, y: f.y, w: f.w, h: f.h, lm: [...lm], alpha: 0, target: f, seen: now })
        } else {
          t.target = f
          t.seen = now
        }
      }
      const k = 1 - Math.exp(-dt * 14) // weiche Annäherung
      for (const [id, t] of tracks) {
        const visible = current.some((f) => f.track === id)
        const f = t.target
        t.x = lerp(t.x, f.x, k)
        t.y = lerp(t.y, f.y, k)
        t.w = lerp(t.w, f.w, k)
        t.h = lerp(t.h, f.h, k)
        const lm = f.landmarks ?? []
        for (let i = 0; i < lm.length; i++) t.lm[i] = lerp(t.lm[i] ?? lm[i], lm[i], k)
        t.alpha = lerp(t.alpha, visible ? 1 : 0, 1 - Math.exp(-dt * (visible ? 10 : 6)))
        if (!visible && t.alpha < 0.02) {
          tracks.delete(id)
          continue
        }
        draw(ctx, t, W, H, now / 1000)
      }
    }
    raf = requestAnimationFrame(frame)
    return () => cancelAnimationFrame(raf)
  }, [])

  return <canvas ref={canvasRef} className="face-overlay" />
}

function draw(ctx: CanvasRenderingContext2D, t: Animated, W: number, H: number, time: number) {
  const known = t.target.known
  const color = known ? '52, 245, 197' : '34, 211, 238'
  const accent = known ? '52, 245, 197' : '168, 85, 247'
  const a = t.alpha
  // gespiegelt
  const x = (1 - t.x - t.w) * W
  const y = t.y * H
  const w = t.w * W
  const h = t.h * H
  const mx = (v: number) => (1 - v) * W
  const my = (v: number) => v * H

  ctx.save()
  ctx.lineCap = 'round'
  ctx.shadowColor = `rgba(${color}, ${0.9 * a})`
  ctx.shadowBlur = 10

  // feiner Rahmen
  ctx.strokeStyle = `rgba(${color}, ${0.25 * a})`
  ctx.lineWidth = 1
  ctx.setLineDash([3, 5])
  ctx.strokeRect(x, y, w, h)
  ctx.setLineDash([])

  // Eckwinkel
  const c = Math.min(w, h) * 0.22
  ctx.strokeStyle = `rgba(${color}, ${a})`
  ctx.lineWidth = 2.5
  ctx.beginPath()
  ctx.moveTo(x, y + c)
  ctx.lineTo(x, y)
  ctx.lineTo(x + c, y)
  ctx.moveTo(x + w - c, y)
  ctx.lineTo(x + w, y)
  ctx.lineTo(x + w, y + c)
  ctx.moveTo(x + w, y + h - c)
  ctx.lineTo(x + w, y + h)
  ctx.lineTo(x + w - c, y + h)
  ctx.moveTo(x + c, y + h)
  ctx.lineTo(x, y + h)
  ctx.lineTo(x, y + h - c)
  ctx.stroke()

  // Abtastlinie im Rahmen
  const scanY = y + ((time * 0.7) % 1) * h
  const grad = ctx.createLinearGradient(0, scanY - h * 0.12, 0, scanY)
  grad.addColorStop(0, `rgba(${color}, 0)`)
  grad.addColorStop(1, `rgba(${color}, ${0.18 * a})`)
  ctx.shadowBlur = 0
  ctx.fillStyle = grad
  ctx.fillRect(x + 2, scanY - h * 0.12, w - 4, h * 0.12)

  // Landmarken: 0 = rechtes Auge (im Bild links), 1 = linkes Auge, 2 = Nase, 3/4 = Mundwinkel
  const lm = t.lm
  if (lm.length >= 10 && lm.some((v) => v > 0)) {
    const p = [0, 1, 2, 3, 4].map((i) => [mx(lm[2 * i]), my(lm[2 * i + 1])])
    ctx.shadowColor = `rgba(${accent}, ${a})`
    ctx.shadowBlur = 8
    ctx.strokeStyle = `rgba(${accent}, ${0.55 * a})`
    ctx.lineWidth = 1.2
    ctx.beginPath()
    const link = (i: number, j: number) => {
      ctx.moveTo(p[i][0], p[i][1])
      ctx.lineTo(p[j][0], p[j][1])
    }
    link(0, 1) // Augen
    link(0, 2) // Auge → Nase
    link(1, 2)
    link(2, 3) // Nase → Mundwinkel
    link(2, 4)
    link(3, 4) // Mund
    link(0, 3) // Wangen
    link(1, 4)
    ctx.stroke()

    // Punkte mit pulsierendem Ring
    const pulse = 0.5 + 0.5 * Math.sin(time * 4)
    for (let i = 0; i < 5; i++) {
      const [px, py] = p[i]
      const r = i === 2 ? 3.2 : 2.6
      ctx.fillStyle = `rgba(255, 255, 255, ${0.95 * a})`
      ctx.beginPath()
      ctx.arc(px, py, r, 0, Math.PI * 2)
      ctx.fill()
      ctx.strokeStyle = `rgba(${accent}, ${(0.35 + 0.4 * pulse) * a})`
      ctx.lineWidth = 1
      ctx.beginPath()
      ctx.arc(px, py, r + 3 + pulse * 3, 0, Math.PI * 2)
      ctx.stroke()
    }
    // Fadenkreuz an der Nase
    const [nx, ny] = p[2]
    ctx.strokeStyle = `rgba(${color}, ${0.5 * a})`
    ctx.beginPath()
    ctx.moveTo(nx - 9, ny)
    ctx.lineTo(nx - 5, ny)
    ctx.moveTo(nx + 5, ny)
    ctx.lineTo(nx + 9, ny)
    ctx.moveTo(nx, ny - 9)
    ctx.lineTo(nx, ny - 5)
    ctx.stroke()
  }

  // Beschriftung über dem Rahmen
  const f = t.target
  const title = known ? f.label.toUpperCase() : 'GUEST'
  const detail = known
    ? `MATCH ${Math.round((f.similarity ?? 0) * 100)}%`
    : `FACE ${Math.round((f.score ?? 0) * 100)}% · NOT STORED`
  ctx.shadowBlur = 0
  ctx.font = '600 11px Consolas, "Cascadia Mono", monospace'
  const tw = Math.max(ctx.measureText(title).width, ctx.measureText(detail).width) + 16
  const ly = Math.max(0, y - 34)
  ctx.fillStyle = `rgba(4, 8, 24, ${0.75 * a})`
  ctx.fillRect(x, ly, tw, 30)
  ctx.fillStyle = `rgba(${color}, ${a})`
  ctx.fillRect(x, ly, 3, 30)
  ctx.fillText(title, x + 9, ly + 13)
  ctx.fillStyle = `rgba(200, 210, 255, ${0.75 * a})`
  ctx.font = '10px Consolas, "Cascadia Mono", monospace'
  ctx.fillText(`${detail}  #${f.track}`, x + 9, ly + 25)
  ctx.restore()
}
