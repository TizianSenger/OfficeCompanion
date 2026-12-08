import { useEffect, useRef } from 'react'
import type { FaceBox } from '../ws/protocol'
import { delaunay } from './delaunay'

/** Netz-Topologie eines Gesichts: wird einmal pro Spur berechnet und dann mit den Punkten mitbewegt. */
interface Topology {
  /** Kanten als Indexpaare (Gesichtspunkte, dann Stirnpunkte) */
  edges: Uint16Array
  /** Zufallsphase je Knoten fürs Funkeln */
  seeds: Float32Array
}

interface Animated {
  x: number
  y: number
  w: number
  h: number
  lm: number[]
  mesh: number[]
  topo: Topology | null
  alpha: number
  target: FaceBox
  seen: number
}

const lerp = (a: number, b: number, t: number) => a + (b - a) * t

/** Bildkoordinaten (0..1, unverspiegelt) → Canvas-Pixel. */
interface Mapping {
  x: (v: number) => number
  y: (v: number) => number
  /** angezeigte Breite/Höhe des ganzen Videobilds in Pixeln */
  sw: number
  sh: number
}

/**
 * Das Video füllt die Fläche mit object-fit: cover (zentriert beschnitten) und ist gespiegelt. Damit die
 * Punkte auch dann exakt sitzen, wenn die Fläche nicht das Seitenverhältnis der Kamera hat (z. B. im
 * Hochformat), wird hier dieselbe Abbildung nachgerechnet.
 */
function videoMapping(canvas: HTMLCanvasElement, W: number, H: number): Mapping {
  const video = canvas.parentElement?.querySelector('video')
  const vw = video?.videoWidth || 4
  const vh = video?.videoHeight || 3
  const s = Math.max(W / vw, H / vh)
  const sw = vw * s
  const sh = vh * s
  const ox = (W - sw) / 2
  const oy = (H - sh) / 2
  return { x: (v) => ox + (1 - v) * sw, y: (v) => oy + v * sh, sw, sh }
}

/*
 * Feste anatomische Punkte von MediaPipe Face Mesh (478 Punkte). Jeder Index bezeichnet in jedem Bild
 * dieselbe Stelle im Gesicht – das Modell misst sie, nichts wird geschätzt. 0–467 Gesicht, 468–477 Iris.
 */
const MESH_POINTS = 468
const FEATURE_LINES: { closed?: boolean; idx: number[] }[] = [
  // Gesichtsumriss: Stirn → Schläfe → Kinn → Schläfe → Stirn
  {
    closed: true,
    idx: [10, 338, 297, 332, 284, 251, 389, 356, 454, 323, 361, 288, 397, 365, 379, 378, 400, 377, 152, 148, 176, 149, 150,
      136, 172, 58, 132, 93, 234, 127, 162, 21, 54, 103, 67, 109]
  },
  { closed: true, idx: [33, 7, 163, 144, 145, 153, 154, 155, 133, 173, 157, 158, 159, 160, 161, 246] }, // Auge
  { closed: true, idx: [263, 249, 390, 373, 374, 380, 381, 382, 362, 398, 384, 385, 386, 387, 388, 466] }, // Auge
  { idx: [70, 63, 105, 66, 107] }, // Braue oben
  { idx: [46, 53, 52, 65, 55] }, // Braue unten
  { idx: [300, 293, 334, 296, 336] },
  { idx: [276, 283, 282, 295, 285] },
  { idx: [10, 151, 9, 8, 168, 6, 197, 195, 5, 4, 1] }, // Mittellinie Stirn → Nasenwurzel → Nasenspitze
  { idx: [98, 97, 2, 326, 327] }, // Nasenunterkante
  { idx: [129, 98] }, // Nasenflügel
  { idx: [358, 327] },
  { closed: true, idx: [61, 146, 91, 181, 84, 17, 314, 405, 321, 375, 291, 409, 270, 269, 267, 0, 37, 39, 40, 185] }, // Lippen außen
  { closed: true, idx: [78, 95, 88, 178, 87, 14, 317, 402, 318, 324, 308, 415, 310, 311, 312, 13, 82, 81, 80, 191] }, // Lippen innen
  { closed: true, idx: [469, 470, 471, 472] }, // Iris
  { closed: true, idx: [474, 475, 476, 477] }
]

const KEY_POINTS: { i: number; label: string }[] = [
  { i: 10, label: 'FOREHEAD' },
  { i: 468, label: 'PUPIL' },
  { i: 473, label: 'PUPIL' },
  { i: 33, label: 'EYE CORNER' },
  { i: 133, label: 'EYE CORNER' },
  { i: 362, label: 'EYE CORNER' },
  { i: 263, label: 'EYE CORNER' },
  { i: 168, label: 'NOSE ROOT' },
  { i: 1, label: 'NOSE TIP' },
  { i: 98, label: 'NOSTRIL' },
  { i: 327, label: 'NOSTRIL' },
  { i: 61, label: 'MOUTH CORNER' },
  { i: 291, label: 'MOUTH CORNER' },
  { i: 152, label: 'CHIN' }
]

/**
 * HUD über dem Kamerabild für jedes erkannte Gesicht: ein Netz aus 478 gemessenen Gesichtspunkten (Stirn bis Kinn, Iris),
 * das sich mit dem Gesicht bewegt, leuchtende Knoten, Abtastlinie, Eckwinkel und Beschriftung.
 * Ohne Landmarkenmodell nur die 5 Punkte des Detektors. Zwischen den Auswertungen wird weich
 * interpoliert (60 fps). Das Video ist gespiegelt dargestellt – daher werden alle x-Koordinaten gespiegelt.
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
      const map = videoMapping(canvas, W, H)

      // Ziele aktualisieren
      const current = facesRef.current
      for (const f of current) {
        const t = tracks.get(f.track)
        if (!t) {
          tracks.set(f.track, {
            x: f.x,
            y: f.y,
            w: f.w,
            h: f.h,
            lm: [...(f.landmarks ?? [])],
            mesh: [...(f.mesh ?? [])],
            topo: null,
            alpha: 0,
            target: f,
            seen: now
          })
        } else {
          t.target = f
          t.seen = now
        }
      }
      const k = 1 - Math.exp(-dt * 16) // weiche Annäherung
      for (const [id, t] of tracks) {
        const visible = current.some((f) => f.track === id)
        const f = t.target
        t.x = lerp(t.x, f.x, k)
        t.y = lerp(t.y, f.y, k)
        t.w = lerp(t.w, f.w, k)
        t.h = lerp(t.h, f.h, k)
        follow(t.lm, f.landmarks ?? [], k)
        const mesh = f.mesh ?? []
        if (mesh.length !== t.mesh.length) {
          t.mesh = [...mesh]
          t.topo = null
        } else {
          follow(t.mesh, mesh, k)
        }
        t.alpha = lerp(t.alpha, visible ? 1 : 0, 1 - Math.exp(-dt * (visible ? 10 : 6)))
        if (!visible && t.alpha < 0.02) {
          tracks.delete(id)
          continue
        }
        draw(ctx, t, map, now / 1000)
      }
    }
    raf = requestAnimationFrame(frame)
    return () => cancelAnimationFrame(raf)
  }, [])

  return <canvas ref={canvasRef} className="face-overlay" />
}

function follow(cur: number[], target: number[], k: number) {
  if (cur.length !== target.length) {
    cur.length = 0
    cur.push(...target)
    return
  }
  for (let i = 0; i < target.length; i++) cur[i] = lerp(cur[i], target[i], k)
}

/**
 * Die gemessenen Gesichtspunkte in Canvas-Pixeln (gespiegelt). Es werden bewusst keine Punkte
 * hinzugeschätzt (z. B. Stirn) – angezeigt wird nur, was das Modell im aktuellen Bild gefunden hat.
 */
function meshPoints(t: Animated, M: Mapping): number[] | null {
  const m = t.mesh
  if (m.length < MESH_POINTS * 2) return null
  const pts: number[] = new Array(m.length)
  for (let i = 0; i < m.length; i += 2) {
    pts[i] = M.x(m[i])
    pts[i + 1] = M.y(m[i + 1])
  }
  return pts
}

function buildTopology(t: Animated, M: Mapping): Topology | null {
  const pts = meshPoints(t, M)
  if (!pts) return null
  const faceW = t.w * M.sw
  // Netz nur über die Gesichtspunkte; die Iris wird als eigener Ring gezeichnet
  const tris = delaunay(pts.slice(0, MESH_POINTS * 2))
  const seen = new Set<number>()
  const edges: number[] = []
  const n = pts.length / 2
  const dist = (a: number, b: number) => Math.hypot(pts[2 * a] - pts[2 * b], pts[2 * a + 1] - pts[2 * b + 1])
  for (const [a, b, c] of tris) {
    // lange, dünne Randdreiecke weglassen
    if (dist(a, b) > faceW * 0.3 || dist(b, c) > faceW * 0.3 || dist(c, a) > faceW * 0.3) continue
    for (const [u, v] of [
      [a, b],
      [b, c],
      [c, a]
    ]) {
      const key = u < v ? u * n + v : v * n + u
      if (seen.has(key)) continue
      seen.add(key)
      edges.push(u, v)
    }
  }
  const seeds = new Float32Array(n)
  for (let i = 0; i < n; i++) seeds[i] = Math.random()
  return { edges: Uint16Array.from(edges), seeds }
}

function draw(ctx: CanvasRenderingContext2D, t: Animated, M: Mapping, time: number) {
  const known = t.target.known
  const color = known ? '52, 245, 197' : '34, 211, 238'
  const accent = known ? '52, 245, 197' : '168, 85, 247'
  const a = t.alpha
  // gespiegelt
  const x = M.x(t.x + t.w)
  const y = M.y(t.y)
  const w = t.w * M.sw
  const h = t.h * M.sh

  if (!t.topo) t.topo = buildTopology(t, M)
  const pts = t.topo ? meshPoints(t, M) : null
  const scanY = y - h * 0.35 + ((time * 0.55) % 1) * h * 1.5

  ctx.save()
  ctx.lineCap = 'round'

  if (pts && t.topo) {
    drawMesh(ctx, pts, t.topo, color, accent, a, time, scanY, h, w)
  } else {
    drawFivePoints(ctx, t, M, color, accent, a, time)
    // Abtastlinie im Rahmen
    const grad = ctx.createLinearGradient(0, scanY - h * 0.12, 0, scanY)
    grad.addColorStop(0, `rgba(${color}, 0)`)
    grad.addColorStop(1, `rgba(${color}, ${0.18 * a})`)
    ctx.fillStyle = grad
    ctx.fillRect(x + 2, scanY - h * 0.12, w - 4, h * 0.12)
  }

  // Eckwinkel (etwas Luft um das Gesicht)
  const px = x - w * 0.08
  const py = y - h * 0.12
  const pw = w * 1.16
  const ph = h * 1.16
  const c = Math.min(pw, ph) * 0.16
  ctx.shadowColor = `rgba(${color}, ${0.9 * a})`
  ctx.shadowBlur = 8
  ctx.strokeStyle = `rgba(${color}, ${0.85 * a})`
  ctx.lineWidth = 2
  ctx.beginPath()
  ctx.moveTo(px, py + c)
  ctx.lineTo(px, py)
  ctx.lineTo(px + c, py)
  ctx.moveTo(px + pw - c, py)
  ctx.lineTo(px + pw, py)
  ctx.lineTo(px + pw, py + c)
  ctx.moveTo(px + pw, py + ph - c)
  ctx.lineTo(px + pw, py + ph)
  ctx.lineTo(px + pw - c, py + ph)
  ctx.moveTo(px + c, py + ph)
  ctx.lineTo(px, py + ph)
  ctx.lineTo(px, py + ph - c)
  ctx.stroke()

  // Beschriftung über dem Rahmen
  const f = t.target
  const title = known ? f.label.toUpperCase() : 'GUEST'
  const detail = known
    ? `MATCH ${Math.round((f.similarity ?? 0) * 100)}%`
    : `FACE ${Math.round((f.score ?? 0) * 100)}% · NOT STORED`
  ctx.shadowBlur = 0
  ctx.font = '600 11px Consolas, "Cascadia Mono", monospace'
  const tw = Math.max(ctx.measureText(title).width, ctx.measureText(detail).width) + 16
  const ly = Math.max(0, py - 34)
  ctx.fillStyle = `rgba(4, 8, 24, ${0.75 * a})`
  ctx.fillRect(px, ly, tw, 30)
  ctx.fillStyle = `rgba(${color}, ${a})`
  ctx.fillRect(px, ly, 3, 30)
  ctx.fillText(title, px + 9, ly + 13)
  ctx.fillStyle = `rgba(200, 210, 255, ${0.75 * a})`
  ctx.font = '10px Consolas, "Cascadia Mono", monospace'
  ctx.fillText(`${detail}  #${f.track}`, px + 9, ly + 25)
  ctx.restore()
}

/**
 * Drahtgitter über die gemessenen Punkte, darüber die Merkmalslinien (Augen, Brauen, Nase, Lippen,
 * Kieferlinie) und die anatomischen Schlüsselpunkte. Die Abtastlinie lässt überstrichene Knoten aufleuchten.
 */
function drawMesh(
  ctx: CanvasRenderingContext2D,
  pts: number[],
  topo: Topology,
  color: string,
  accent: string,
  a: number,
  time: number,
  scanY: number,
  h: number,
  w: number
) {
  ctx.globalCompositeOperation = 'lighter'

  // Kanten
  ctx.shadowColor = `rgba(${color}, ${a})`
  ctx.shadowBlur = 6
  ctx.strokeStyle = `rgba(${color}, ${0.2 * a})`
  ctx.lineWidth = 0.8
  ctx.beginPath()
  const e = topo.edges
  for (let i = 0; i < e.length; i += 2) {
    ctx.moveTo(pts[2 * e[i]], pts[2 * e[i] + 1])
    ctx.lineTo(pts[2 * e[i + 1]], pts[2 * e[i + 1] + 1])
  }
  ctx.stroke()

  // Kanten nahe der Abtastlinie heller
  const band = h * 0.07
  ctx.strokeStyle = `rgba(${color}, ${0.55 * a})`
  ctx.lineWidth = 1.1
  ctx.beginPath()
  for (let i = 0; i < e.length; i += 2) {
    const y1 = pts[2 * e[i] + 1]
    const y2 = pts[2 * e[i + 1] + 1]
    if (Math.abs((y1 + y2) / 2 - scanY) < band) {
      ctx.moveTo(pts[2 * e[i]], y1)
      ctx.lineTo(pts[2 * e[i + 1]], pts[2 * e[i + 1] + 1])
    }
  }
  ctx.stroke()

  // Knoten
  ctx.shadowBlur = 0
  const n = pts.length / 2
  for (let i = 0; i < n; i++) {
    const px = pts[2 * i]
    const py = pts[2 * i + 1]
    const seed = topo.seeds[i]
    const twinkle = 0.5 + 0.5 * Math.sin(time * (1.5 + seed * 2) + seed * 40)
    const scan = Math.exp(-(((py - scanY) / band) ** 2))
    const glow = Math.min(1, (seed > 0.92 ? 0.55 * twinkle : 0) + scan * 0.9)
    if (glow > 0.08) {
      const r = 3 + glow * 6
      const g = ctx.createRadialGradient(px, py, 0, px, py, r)
      g.addColorStop(0, `rgba(${color}, ${0.7 * glow * a})`)
      g.addColorStop(1, `rgba(${color}, 0)`)
      ctx.fillStyle = g
      ctx.beginPath()
      ctx.arc(px, py, r, 0, Math.PI * 2)
      ctx.fill()
    }
    ctx.fillStyle = `rgba(220, 255, 255, ${(0.4 + 0.3 * twinkle + 0.4 * glow) * a})`
    ctx.beginPath()
    ctx.arc(px, py, 0.9 + 0.6 * glow, 0, Math.PI * 2)
    ctx.fill()
  }

  // Merkmalslinien: Augen, Brauen, Nasenrücken, Nasenflügel, Lippen, Kieferlinie
  ctx.shadowColor = `rgba(${accent}, ${a})`
  ctx.shadowBlur = 8
  ctx.strokeStyle = `rgba(${accent}, ${0.75 * a})`
  ctx.lineWidth = 1.3
  ctx.lineJoin = 'round'
  ctx.beginPath()
  for (const line of FEATURE_LINES) {
    const idx = line.idx
    ctx.moveTo(pts[2 * idx[0]], pts[2 * idx[0] + 1])
    for (let k = 1; k < idx.length; k++) ctx.lineTo(pts[2 * idx[k]], pts[2 * idx[k] + 1])
    if (line.closed) ctx.closePath()
  }
  ctx.stroke()

  // Anatomische Schlüsselpunkte mit pulsierendem Ring (bei großen Gesichtern beschriftet)
  const pulse = 0.5 + 0.5 * Math.sin(time * 4)
  const labels = w > 170
  ctx.shadowBlur = 0
  ctx.font = '600 9px Consolas, "Cascadia Mono", monospace'
  const labelled = new Set<string>()
  for (const { i, label } of KEY_POINTS) {
    const px = pts[2 * i]
    const py = pts[2 * i + 1]
    ctx.fillStyle = `rgba(255, 255, 255, ${0.95 * a})`
    ctx.beginPath()
    ctx.arc(px, py, 2.2, 0, Math.PI * 2)
    ctx.fill()
    ctx.strokeStyle = `rgba(${accent}, ${(0.4 + 0.4 * pulse) * a})`
    ctx.lineWidth = 1
    ctx.beginPath()
    ctx.arc(px, py, 4.5 + pulse * 2.5, 0, Math.PI * 2)
    ctx.stroke()
    // je Merkmal nur eine Beschriftung (auf der Außenseite), damit es übersichtlich bleibt
    if (labels && !labelled.has(label)) {
      labelled.add(label)
      ctx.fillStyle = `rgba(200, 230, 255, ${0.7 * a})`
      ctx.fillText(label, px + 8, py - 6)
    }
  }
  ctx.globalCompositeOperation = 'source-over'
}

/** Rückfall ohne Landmarkenmodell: 5 Punkte (Augen, Nase, Mundwinkel) mit Verbindungslinien. */
function drawFivePoints(
  ctx: CanvasRenderingContext2D,
  t: Animated,
  M: Mapping,
  color: string,
  accent: string,
  a: number,
  time: number
) {
  const lm = t.lm
  if (lm.length < 10 || !lm.some((v) => v > 0)) return
  const p = [0, 1, 2, 3, 4].map((i) => [M.x(lm[2 * i]), M.y(lm[2 * i + 1])])
  ctx.shadowColor = `rgba(${accent}, ${a})`
  ctx.shadowBlur = 8
  ctx.strokeStyle = `rgba(${accent}, ${0.55 * a})`
  ctx.lineWidth = 1.2
  ctx.beginPath()
  for (const [i, j] of [
    [0, 1],
    [0, 2],
    [1, 2],
    [2, 3],
    [2, 4],
    [3, 4],
    [0, 3],
    [1, 4]
  ]) {
    ctx.moveTo(p[i][0], p[i][1])
    ctx.lineTo(p[j][0], p[j][1])
  }
  ctx.stroke()
  const pulse = 0.5 + 0.5 * Math.sin(time * 4)
  for (let i = 0; i < 5; i++) {
    const [px, py] = p[i]
    const r = i === 2 ? 3.2 : 2.6
    ctx.fillStyle = `rgba(255, 255, 255, ${0.95 * a})`
    ctx.beginPath()
    ctx.arc(px, py, r, 0, Math.PI * 2)
    ctx.fill()
    ctx.strokeStyle = `rgba(${color}, ${(0.35 + 0.4 * pulse) * a})`
    ctx.lineWidth = 1
    ctx.beginPath()
    ctx.arc(px, py, r + 3 + pulse * 3, 0, Math.PI * 2)
    ctx.stroke()
  }
}
