import type { WeatherCard } from '../../ws/protocol'
import { WeatherIcon } from './WeatherIcon'

const deg = (v: number | null) => (v === null ? '–' : `${Math.round(v)}°`)

/**
 * Wetter wie auf einem Smart Display: jetzt (großes Symbol, Temperatur, gefühlt, Wind, Luftfeuchte),
 * die nächsten Stunden als Temperaturkurve mit Symbolen, die nächsten Tage als Kacheln mit Spannweite.
 */
export function WeatherView({ card }: { card: WeatherCard }) {
  const { now } = card
  // alle 3 Stunden, höchstens 8 Werte
  const hours = card.hours.filter((_, i) => i % 3 === 0).slice(0, 8)
  const allMin = Math.min(...card.days.map((d) => d.min ?? Infinity))
  const allMax = Math.max(...card.days.map((d) => d.max ?? -Infinity))
  const span = allMax - allMin || 1

  return (
    <div className="weather-view">
      <div className="weather-now">
        <WeatherIcon kind={now.icon} day={now.day} size={96} />
        <div className="weather-now-main">
          <div className="weather-temp">{deg(now.temperature)}</div>
          <div className="weather-desc">{now.description}</div>
        </div>
        <dl className="weather-facts">
          {now.feelsLike !== null && (
            <>
              <dt>Feels like</dt>
              <dd>{deg(now.feelsLike)}</dd>
            </>
          )}
          {now.wind !== null && (
            <>
              <dt>Wind</dt>
              <dd>{Math.round(now.wind)} km/h</dd>
            </>
          )}
          {now.humidity !== null && (
            <>
              <dt>Humidity</dt>
              <dd>{now.humidity} %</dd>
            </>
          )}
          {card.sunrise && card.sunset && (
            <>
              <dt>Sun</dt>
              <dd>
                ↑ {card.sunrise} · ↓ {card.sunset}
              </dd>
            </>
          )}
        </dl>
      </div>

      {hours.length > 1 && <HourStrip hours={hours} />}

      <div className="weather-days">
        {card.days.map((d) => {
          const left = d.min === null ? 0 : ((d.min - allMin) / span) * 100
          const width = d.min === null || d.max === null ? 0 : ((d.max - d.min) / span) * 100
          return (
            <div key={d.label} className="weather-day" title={d.description}>
              <span className="weather-day-label">{d.label}</span>
              <WeatherIcon kind={d.icon} size={36} />
              <span className="weather-day-temps">
                <span className="hi">{deg(d.max)}</span> <span className="lo">{deg(d.min)}</span>
              </span>
              <span className="weather-range" aria-hidden>
                <span style={{ left: `${left}%`, width: `${Math.max(width, 4)}%` }} />
              </span>
              <span className="weather-day-rain">
                {d.rainChance !== null && d.rainChance > 0 ? `💧 ${d.rainChance} %` : ' '}
              </span>
            </div>
          )
        })}
      </div>
    </div>
  )
}

/** Stundenverlauf: Uhrzeit, Symbol, Temperatur; darüber eine dünne Temperaturkurve. */
function HourStrip({ hours }: { hours: WeatherCard['hours'] }) {
  const temps = hours.map((h) => h.temperature ?? 0)
  const lo = Math.min(...temps)
  const hi = Math.max(...temps)
  const n = hours.length
  // Koordinaten in Prozent der Breite (Spaltenmitten), Höhe 40
  const pts = temps.map((t, i) => [((i + 0.5) / n) * 100, 34 - ((t - lo) / (hi - lo || 1)) * 26])
  const d = pts.map(([x, y], i) => `${i === 0 ? 'M' : 'L'} ${x} ${y}`).join(' ')
  return (
    <div className="weather-hours">
      <svg className="weather-hours-line" viewBox="0 0 100 40" preserveAspectRatio="none" aria-hidden>
        <path d={`${d} L ${pts[n - 1][0]} 40 L ${pts[0][0]} 40 Z`} className="area" />
        <path d={d} className="line" vectorEffect="non-scaling-stroke" />
      </svg>
      <div className="weather-hours-cols" style={{ gridTemplateColumns: `repeat(${n}, 1fr)` }}>
        {hours.map((h, i) => (
          <div key={h.time + i} className="weather-hour" title={h.rainChance ? `Rain ${h.rainChance} %` : undefined}>
            <span className="t">{deg(h.temperature)}</span>
            <WeatherIcon kind={h.icon} day={h.day} size={34} />
            <span className="time">{i === 0 ? 'Now' : h.time}</span>
          </div>
        ))}
      </div>
    </div>
  )
}
