/**
 * Delaunay-Triangulierung (Bowyer-Watson) für ein paar hundert Punkte – reicht für das Gesichtsnetz,
 * das je Gesicht nur einmal berechnet wird.
 *
 * @param pts x0, y0, x1, y1 …
 * @returns Dreiecke als Indextripel
 */
export function delaunay(pts: number[]): [number, number, number][] {
  const n = pts.length / 2
  if (n < 3) return []
  let minX = Infinity
  let minY = Infinity
  let maxX = -Infinity
  let maxY = -Infinity
  for (let i = 0; i < n; i++) {
    minX = Math.min(minX, pts[2 * i])
    maxX = Math.max(maxX, pts[2 * i])
    minY = Math.min(minY, pts[2 * i + 1])
    maxY = Math.max(maxY, pts[2 * i + 1])
  }
  const d = Math.max(maxX - minX, maxY - minY) * 20 || 1
  const cx = (minX + maxX) / 2
  const cy = (minY + maxY) / 2
  // Punkte plus ein großes Hilfsdreieck (Indizes n, n+1, n+2)
  const P = [...pts, cx - d, cy - d, cx + d, cy - d, cx, cy + d]
  const x = (i: number) => P[2 * i]
  const y = (i: number) => P[2 * i + 1]

  interface Tri {
    a: number
    b: number
    c: number
    ux: number
    uy: number
    r2: number
  }
  const make = (a: number, b: number, c: number): Tri => {
    const ax = x(a)
    const ay = y(a)
    const bx = x(b)
    const by = y(b)
    const cx2 = x(c)
    const cy2 = y(c)
    const D = 2 * (ax * (by - cy2) + bx * (cy2 - ay) + cx2 * (ay - by)) || 1e-12
    const a2 = ax * ax + ay * ay
    const b2 = bx * bx + by * by
    const c2 = cx2 * cx2 + cy2 * cy2
    const ux = (a2 * (by - cy2) + b2 * (cy2 - ay) + c2 * (ay - by)) / D
    const uy = (a2 * (cx2 - bx) + b2 * (ax - cx2) + c2 * (bx - ax)) / D
    return { a, b, c, ux, uy, r2: (ax - ux) ** 2 + (ay - uy) ** 2 }
  }

  let tris: Tri[] = [make(n, n + 1, n + 2)]
  for (let i = 0; i < n; i++) {
    const px = x(i)
    const py = y(i)
    const bad: Tri[] = []
    const keep: Tri[] = []
    for (const t of tris) {
      if ((px - t.ux) ** 2 + (py - t.uy) ** 2 < t.r2) bad.push(t)
      else keep.push(t)
    }
    // Rand des Lochs: Kanten, die nur zu einem "schlechten" Dreieck gehören
    const edges = new Map<string, [number, number]>()
    for (const t of bad) {
      for (const [u, v] of [
        [t.a, t.b],
        [t.b, t.c],
        [t.c, t.a]
      ]) {
        const key = u < v ? `${u},${v}` : `${v},${u}`
        if (edges.has(key)) edges.delete(key)
        else edges.set(key, [u, v])
      }
    }
    for (const [u, v] of edges.values()) keep.push(make(u, v, i))
    tris = keep
  }
  return tris.filter((t) => t.a < n && t.b < n && t.c < n).map((t) => [t.a, t.b, t.c])
}

/** Konvexe Hülle (Andrew's Monotone Chain), Indizes gegen den Uhrzeigersinn. */
export function convexHull(pts: number[]): number[] {
  const idx = Array.from({ length: pts.length / 2 }, (_, i) => i).sort(
    (i, j) => pts[2 * i] - pts[2 * j] || pts[2 * i + 1] - pts[2 * j + 1]
  )
  const cross = (o: number, a: number, b: number) =>
    (pts[2 * a] - pts[2 * o]) * (pts[2 * b + 1] - pts[2 * o + 1]) -
    (pts[2 * a + 1] - pts[2 * o + 1]) * (pts[2 * b] - pts[2 * o])
  const build = (order: number[]) => {
    const h: number[] = []
    for (const i of order) {
      while (h.length >= 2 && cross(h[h.length - 2], h[h.length - 1], i) <= 0) h.pop()
      h.push(i)
    }
    h.pop()
    return h
  }
  return [...build(idx), ...build([...idx].reverse())]
}
