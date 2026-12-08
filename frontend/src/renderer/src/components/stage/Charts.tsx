import { useLayoutEffect, useRef, useState } from 'react'

/**
 * Kleine SVG-Diagramme für die Bühne. Regeln (Dataviz): eine y-Achse, dünne Marken (Balken ≤ 24 px mit
 * 4 px runder Spitze, Linien 2 px, Punkte r 4 mit Ring in Flächenfarbe), zurückhaltende Gitterlinien,
 * sparsame Direktbeschriftung, Legende ab zwei Reihen, Farben in fester Reihenfolge (--series-1 … 8),
 * Text immer in Textfarben. Jede Marke hat einen Tooltip (<title>).
 */

export interface Series {
  name: string
  values: (number | null)[]
}

export const SERIES_COLORS = Array.from({ length: 8 }, (_, i) => `var(--series-${i + 1})`)

export function useSize<T extends HTMLElement>() {
  const ref = useRef<T>(null)
  const [size, setSize] = useState({ w: 0, h: 0 })
  useLayoutEffect(() => {
    const el = ref.current
    if (!el) return
    const ro = new ResizeObserver(([e]) => setSize({ w: Math.floor(e.contentRect.width), h: Math.floor(e.contentRect.height) }))
    ro.observe(el)
    return () => ro.disconnect()
  }, [])
  return [ref, size] as const
}

export function formatNumber(v: number): string {
  const abs = Math.abs(v)
  if (abs >= 1e9) return `${+(v / 1e9).toFixed(1)}B`
  if (abs >= 1e6) return `${+(v / 1e6).toFixed(1)}M`
  if (abs >= 1e4) return `${+(v / 1e3).toFixed(1)}K`
  if (Number.isInteger(v)) return v.toLocaleString('en-US')
  return v.toLocaleString('en-US', { maximumFractionDigits: abs < 1 ? 3 : abs < 100 ? 1 : 0 })
}

/** Runde Achsenwerte (1, 2, 5 × 10^n). */
function niceTicks(min: number, max: number, count = 5): number[] {
  if (min === max) max = min + 1
  const raw = (max - min) / count
  const mag = 10 ** Math.floor(Math.log10(raw))
  const step = [1, 2, 2.5, 5, 10].map((m) => m * mag).find((s) => s >= raw) ?? 10 * mag
  const start = Math.floor(min / step) * step
  const ticks: number[] = []
  for (let v = start; v <= max + step * 0.001; v += step) ticks.push(+v.toFixed(10))
  if (ticks[ticks.length - 1] < max) ticks.push(+(ticks[ticks.length - 1] + step).toFixed(10))
  return ticks
}

function extent(series: Series[]): [number, number] {
  const all = series.flatMap((s) => s.values.filter((v): v is number => v !== null))
  return [Math.min(0, ...all), Math.max(0, ...all)]
}

function Legend({ series }: { series: Series[] }) {
  if (series.length < 2) return null
  return (
    <div className="chart-legend">
      {series.map((s, i) => (
        <span key={s.name}>
          <i style={{ background: SERIES_COLORS[i] }} />
          {s.name}
        </span>
      ))}
    </div>
  )
}

const unitText = (v: number, unit: string) => `${formatNumber(v)}${unit ? (unit === '%' ? ' %' : ` ${unit}`) : ''}`

// ---- Balken ---------------------------------------------------------------------------------

/** Säulen (wenige, kurze Beschriftungen) oder liegende Balken (viele/lange Beschriftungen). */
export function BarChart({ labels, series, unit }: { labels: string[]; series: Series[]; unit: string }) {
  const [ref, { w, h }] = useSize<HTMLDivElement>()
  const horizontal = labels.length > 8 || labels.some((l) => l.length > 10)
  return (
    <div className="chart">
      <Legend series={series} />
      <div ref={ref} className="chart-area">
        {w > 0 && h > 0 && (horizontal ? <HBars w={w} h={h} labels={labels} series={series} unit={unit} /> : <Columns w={w} h={h} labels={labels} series={series} unit={unit} />)}
      </div>
    </div>
  )
}

function Columns({ w, h, labels, series, unit }: { w: number; h: number; labels: string[]; series: Series[]; unit: string }) {
  const [lo, hi] = extent(series)
  const ticks = niceTicks(lo, hi)
  const y0 = ticks[0]
  const y1 = ticks[ticks.length - 1]
  const left = 8 + Math.max(...ticks.map((t) => formatNumber(t).length)) * 7
  const top = 18
  const bottom = 26
  const plotH = h - top - bottom
  const band = (w - left - 8) / labels.length
  const barW = Math.min(24, (band * 0.7) / series.length)
  const gap = 2
  const y = (v: number) => top + plotH - ((v - y0) / (y1 - y0)) * plotH
  const labelAll = series.length === 1 && labels.length <= 12
  return (
    <svg width={w} height={h} className="chart-svg">
      {ticks.map((t) => (
        <g key={t}>
          <line x1={left} x2={w - 8} y1={y(t)} y2={y(t)} className={t === 0 ? 'axis' : 'grid'} />
          <text x={left - 6} y={y(t) + 4} className="tick" textAnchor="end">
            {formatNumber(t)}
          </text>
        </g>
      ))}
      {labels.map((label, i) => {
        const groupW = series.length * barW + (series.length - 1) * gap
        const gx = left + i * band + (band - groupW) / 2
        return (
          <g key={label + i}>
            {series.map((s, k) => {
              const v = s.values[i]
              if (v === null) return null
              const x = gx + k * (barW + gap)
              const yTop = y(Math.max(v, 0))
              const height = Math.max(1, Math.abs(y(v) - y(0)))
              return (
                <g key={s.name}>
                  <path d={roundedBar(x, yTop, barW, height, v >= 0)} fill={SERIES_COLORS[k]} className="bar">
                    <title>{`${label} · ${s.name}: ${unitText(v, unit)}`}</title>
                  </path>
                  {labelAll && (
                    <text x={x + barW / 2} y={v >= 0 ? yTop - 5 : yTop + height + 14} className="value" textAnchor="middle">
                      {formatNumber(v)}
                    </text>
                  )}
                </g>
              )
            })}
            <text x={left + i * band + band / 2} y={h - 8} className="tick" textAnchor="middle">
              {label}
            </text>
          </g>
        )
      })}
    </svg>
  )
}

function HBars({ w, h, labels, series, unit }: { w: number; h: number; labels: string[]; series: Series[]; unit: string }) {
  const [lo, hi] = extent(series)
  const ticks = niceTicks(lo, hi, 4)
  const x0v = ticks[0]
  const x1v = ticks[ticks.length - 1]
  const left = Math.min(w * 0.38, 10 + Math.max(...labels.map((l) => l.length)) * 7)
  const right = 56
  const top = 6
  const band = (h - top - 22) / labels.length
  const barH = Math.min(24, Math.max(4, (band * 0.72) / series.length))
  const gap = 2
  const x = (v: number) => left + ((v - x0v) / (x1v - x0v)) * (w - left - right)
  return (
    <svg width={w} height={h} className="chart-svg">
      {ticks.map((t) => (
        <g key={t}>
          <line y1={top} y2={h - 22} x1={x(t)} x2={x(t)} className={t === 0 ? 'axis' : 'grid'} />
          <text x={x(t)} y={h - 6} className="tick" textAnchor="middle">
            {formatNumber(t)}
          </text>
        </g>
      ))}
      {labels.map((label, i) => {
        const groupH = series.length * barH + (series.length - 1) * gap
        const gy = top + i * band + (band - groupH) / 2
        return (
          <g key={label + i}>
            <text x={left - 8} y={top + i * band + band / 2 + 4} className="tick label" textAnchor="end">
              {label.length > 24 ? `${label.slice(0, 23)}…` : label}
            </text>
            {series.map((s, k) => {
              const v = s.values[i]
              if (v === null) return null
              const yy = gy + k * (barH + gap)
              const xs = x(Math.min(v, 0))
              const len = Math.max(1, Math.abs(x(v) - x(0)))
              return (
                <g key={s.name}>
                  <path d={roundedHBar(xs, yy, len, barH, v >= 0)} fill={SERIES_COLORS[k]} className="bar h">
                    <title>{`${label} · ${s.name}: ${unitText(v, unit)}`}</title>
                  </path>
                  {series.length === 1 && barH >= 10 && (
                    <text x={x(v) + (v >= 0 ? 6 : -6)} y={yy + barH / 2 + 4} className="value" textAnchor={v >= 0 ? 'start' : 'end'}>
                      {formatNumber(v)}
                    </text>
                  )}
                </g>
              )
            })}
          </g>
        )
      })}
    </svg>
  )
}

/** Balken mit 4 px runder Spitze, gerade an der Grundlinie. */
function roundedBar(x: number, y: number, w: number, h: number, up: boolean): string {
  const r = Math.min(4, w / 2, h)
  return up
    ? `M ${x} ${y + h} V ${y + r} Q ${x} ${y} ${x + r} ${y} H ${x + w - r} Q ${x + w} ${y} ${x + w} ${y + r} V ${y + h} Z`
    : `M ${x} ${y} V ${y + h - r} Q ${x} ${y + h} ${x + r} ${y + h} H ${x + w - r} Q ${x + w} ${y + h} ${x + w} ${y + h - r} V ${y} Z`
}

function roundedHBar(x: number, y: number, w: number, h: number, right: boolean): string {
  const r = Math.min(4, h / 2, w)
  return right
    ? `M ${x} ${y} H ${x + w - r} Q ${x + w} ${y} ${x + w} ${y + r} V ${y + h - r} Q ${x + w} ${y + h} ${x + w - r} ${y + h} H ${x} Z`
    : `M ${x + w} ${y} H ${x + r} Q ${x} ${y} ${x} ${y + r} V ${y + h - r} Q ${x} ${y + h} ${x + r} ${y + h} H ${x + w} Z`
}

// ---- Linien ---------------------------------------------------------------------------------

export function LineChart({ labels, series, unit }: { labels: string[]; series: Series[]; unit: string }) {
  const [ref, { w, h }] = useSize<HTMLDivElement>()
  return (
    <div className="chart">
      <Legend series={series} />
      <div ref={ref} className="chart-area">
        {w > 0 && h > 0 && <Lines w={w} h={h} labels={labels} series={series} unit={unit} />}
      </div>
    </div>
  )
}

function Lines({ w, h, labels, series, unit }: { w: number; h: number; labels: string[]; series: Series[]; unit: string }) {
  const all = series.flatMap((s) => s.values.filter((v): v is number => v !== null))
  const ticks = niceTicks(Math.min(...all), Math.max(...all))
  const y0 = ticks[0]
  const y1 = ticks[ticks.length - 1]
  const left = 8 + Math.max(...ticks.map((t) => formatNumber(t).length)) * 7
  const right = 48
  const top = 14
  const bottom = 26
  const plotW = w - left - right
  const plotH = h - top - bottom
  const x = (i: number) => left + (labels.length === 1 ? plotW / 2 : (i / (labels.length - 1)) * plotW)
  const y = (v: number) => top + plotH - ((v - y0) / (y1 - y0)) * plotH
  const every = Math.max(1, Math.ceil((labels.length * 60) / plotW))
  return (
    <svg width={w} height={h} className="chart-svg">
      {ticks.map((t) => (
        <g key={t}>
          <line x1={left} x2={w - right} y1={y(t)} y2={y(t)} className="grid" />
          <text x={left - 6} y={y(t) + 4} className="tick" textAnchor="end">
            {formatNumber(t)}
          </text>
        </g>
      ))}
      {labels.map((l, i) =>
        i % every === 0 || i === labels.length - 1 ? (
          <text key={l + i} x={x(i)} y={h - 8} className="tick" textAnchor="middle">
            {l}
          </text>
        ) : null
      )}
      {series.map((s, k) => {
        const pts = s.values.map((v, i) => (v === null ? null : ([x(i), y(v)] as const)))
        const d = pts.reduce((acc, p, i) => (p ? `${acc}${acc && pts[i - 1] ? ' L' : ' M'} ${p[0]} ${p[1]}` : acc), '')
        const lastIdx = s.values.map((v, i) => (v === null ? -1 : i)).reduce((a, b) => Math.max(a, b), -1)
        return (
          <g key={s.name}>
            <path d={d} fill="none" stroke={SERIES_COLORS[k]} strokeWidth={2} strokeLinejoin="round" strokeLinecap="round" className="line" pathLength={1} />
            {pts.map((p, i) =>
              p ? (
                <circle key={i} cx={p[0]} cy={p[1]} r={i === lastIdx ? 4 : 3} fill={SERIES_COLORS[k]} className="dot">
                  <title>{`${labels[i]} · ${s.name}: ${unitText(s.values[i] as number, unit)}`}</title>
                </circle>
              ) : null
            )}
            {lastIdx >= 0 && series.length <= 4 && (
              <text x={x(lastIdx) + 8} y={y(s.values[lastIdx] as number) + 4} className="value">
                {formatNumber(s.values[lastIdx] as number)}
              </text>
            )}
          </g>
        )
      })}
    </svg>
  )
}

// ---- Ring (Anteile) -------------------------------------------------------------------------

export function DonutChart({ labels, values, unit }: { labels: string[]; values: number[]; unit: string }) {
  const [ref, { w, h }] = useSize<HTMLDivElement>()
  // höchstens 6 Teile, der Rest wird "Other"
  const items = labels.map((l, i) => ({ label: l, value: Math.max(0, values[i] ?? 0) })).sort((a, b) => b.value - a.value)
  const parts = items.length > 6 ? [...items.slice(0, 5), { label: 'Other', value: items.slice(5).reduce((s, p) => s + p.value, 0) }] : items
  const total = parts.reduce((s, p) => s + p.value, 0) || 1
  const size = Math.min(w * 0.5, h, 300)
  const r = size / 2 - 4
  const inner = r * 0.62
  const cx = size / 2
  const cy = size / 2
  let angle = -Math.PI / 2
  return (
    <div className="chart donut">
      <div ref={ref} className="chart-area donut-area">
        {w > 0 && h > 0 && (
          <svg width={size} height={size} className="chart-svg">
            {parts.map((p, i) => {
              const a0 = angle
              const a1 = angle + (p.value / total) * Math.PI * 2
              angle = a1
              if (p.value <= 0) return null
              return (
                <path key={p.label} d={arc(cx, cy, r, inner, a0, a1)} fill={SERIES_COLORS[i]} className="slice">
                  <title>{`${p.label}: ${unitText(p.value, unit)} (${Math.round((p.value / total) * 100)} %)`}</title>
                </path>
              )
            })}
            {unit !== '%' && (
              <text x={cx} y={cy + 6} textAnchor="middle" className="donut-total">
                {unitText(total, unit)}
              </text>
            )}
          </svg>
        )}
        <ul className="donut-legend">
          {parts.map((p, i) => (
            <li key={p.label}>
              <i style={{ background: SERIES_COLORS[i] }} />
              <span className="name">{p.label}</span>
              <span className="num">{Math.round((p.value / total) * 100)} %</span>
            </li>
          ))}
        </ul>
      </div>
    </div>
  )
}

/** Ringsegment; 2 px Lücke in Flächenfarbe kommt per CSS-Kontur. */
function arc(cx: number, cy: number, r: number, inner: number, a0: number, a1: number): string {
  if (a1 - a0 >= Math.PI * 2 - 1e-6) a1 = a0 + Math.PI * 2 - 1e-4
  const large = a1 - a0 > Math.PI ? 1 : 0
  const p = (rad: number, a: number) => `${cx + Math.cos(a) * rad} ${cy + Math.sin(a) * rad}`
  return `M ${p(r, a0)} A ${r} ${r} 0 ${large} 1 ${p(r, a1)} L ${p(inner, a1)} A ${inner} ${inner} 0 ${large} 0 ${p(inner, a0)} Z`
}
