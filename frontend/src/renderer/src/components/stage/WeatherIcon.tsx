import type { WeatherIcon as Kind } from '../../ws/protocol'

/** Wolke aus Kreisen (viewBox 64×64), unten gerade. */
function Cloud({ dark, dx = 0, dy = 0 }: { dark?: boolean; dx?: number; dy?: number }) {
  const fill = dark ? '#7c86a8' : '#dfe6f5'
  const shade = dark ? '#5d6688' : '#b9c4dc'
  return (
    <g transform={`translate(${dx} ${dy})`} className="wi-cloud">
      <circle cx="22" cy="38" r="10" fill={shade} />
      <circle cx="35" cy="30" r="14" fill={fill} />
      <circle cx="47" cy="38" r="10" fill={fill} />
      <rect x="22" y="36" width="25" height="12" fill={fill} />
      <circle cx="22" cy="38" r="9" fill={fill} />
    </g>
  )
}

function Sun({ cx = 32, cy = 32, r = 11 }: { cx?: number; cy?: number; r?: number }) {
  return (
    <g className="wi-sun">
      <g className="wi-rays" style={{ transformOrigin: `${cx}px ${cy}px` }}>
        {Array.from({ length: 8 }, (_, i) => {
          const a = (i * Math.PI) / 4
          return (
            <line
              key={i}
              x1={cx + Math.cos(a) * (r + 4)}
              y1={cy + Math.sin(a) * (r + 4)}
              x2={cx + Math.cos(a) * (r + 9)}
              y2={cy + Math.sin(a) * (r + 9)}
              stroke="#fbbf24"
              strokeWidth="3"
              strokeLinecap="round"
            />
          )
        })}
      </g>
      <circle cx={cx} cy={cy} r={r} fill="#fbbf24" />
      <circle cx={cx} cy={cy} r={r} fill="url(#wi-sun-glow)" />
    </g>
  )
}

function Moon({ cx = 32, cy = 30, r = 12 }: { cx?: number; cy?: number; r?: number }) {
  return (
    <g className="wi-moon">
      <path
        d={`M ${cx + r * 0.3} ${cy - r} A ${r} ${r} 0 1 0 ${cx + r} ${cy + r * 0.45} A ${r * 0.85} ${r * 0.85} 0 1 1 ${cx + r * 0.3} ${cy - r} Z`}
        fill="#c7d2fe"
      />
    </g>
  )
}

function Drops({ kind }: { kind: 'rain' | 'drizzle' | 'snow' | 'sleet' }) {
  const xs = [24, 34, 44]
  return (
    <g>
      {xs.map((x, i) => {
        const snow = kind === 'snow' || (kind === 'sleet' && i === 1)
        const style = { animationDelay: `${i * 0.35}s` }
        if (snow) return <circle key={i} className="wi-flake" style={style} cx={x} cy="52" r="2.6" fill="#f1f5ff" />
        if (kind === 'drizzle') return <circle key={i} className="wi-drop" style={style} cx={x} cy="52" r="1.8" fill="#60a5fa" />
        return <line key={i} className="wi-drop" style={style} x1={x} y1="49" x2={x - 2} y2="56" stroke="#60a5fa" strokeWidth="2.5" strokeLinecap="round" />
      })}
    </g>
  )
}

/** Animiertes Wettersymbol (Smart-Display-Stil). */
export function WeatherIcon({ kind, day = true, size = 64 }: { kind: Kind; day?: boolean; size?: number }) {
  const sky = day ? <Sun cx={22} cy={22} r={8} /> : <Moon cx={22} cy={20} r={9} />
  return (
    <svg className={`weather-icon wi-${kind}`} width={size} height={size} viewBox="0 0 64 64" aria-label={kind} role="img">
      <defs>
        <radialGradient id="wi-sun-glow">
          <stop offset="0%" stopColor="#fff7d6" stopOpacity="0.9" />
          <stop offset="100%" stopColor="#fbbf24" stopOpacity="0" />
        </radialGradient>
      </defs>
      {kind === 'clear' && (day ? <Sun /> : <Moon />)}
      {kind === 'partly' && (
        <>
          {sky}
          <Cloud dx={4} dy={4} />
        </>
      )}
      {kind === 'cloudy' && (
        <>
          <Cloud dark dx={-6} dy={-8} />
          <Cloud dx={2} dy={2} />
        </>
      )}
      {kind === 'fog' && (
        <>
          <Cloud dy={-6} />
          {[46, 52, 58].map((y, i) => (
            <line key={y} className="wi-fog" style={{ animationDelay: `${i * 0.6}s` }} x1="14" y1={y} x2="50" y2={y} stroke="#cbd5e1" strokeWidth="3" strokeLinecap="round" />
          ))}
        </>
      )}
      {(kind === 'rain' || kind === 'drizzle' || kind === 'snow' || kind === 'sleet') && (
        <>
          <Drops kind={kind} />
          <Cloud dark={kind === 'rain'} dy={-6} />
        </>
      )}
      {kind === 'thunder' && (
        <>
          <polygon className="wi-bolt" points="33,38 26,52 32,52 28,62 40,46 34,46 38,38" fill="#fde047" />
          <Cloud dark dy={-6} />
        </>
      )}
    </svg>
  )
}
