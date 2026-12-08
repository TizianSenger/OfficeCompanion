import type { CameraState } from '../camera/useCamera'
import type { PresenceInfo } from '../useAssistant'
import type { FaceBox } from '../ws/protocol'

interface Props {
  attachVideo: (el: HTMLVideoElement | null) => void
  state: CameraState
  error: string | null
  enabled: boolean
  setEnabled: (on: boolean) => void
  faces: FaceBox[]
  faceMs: number | null
  presence: PresenceInfo
  onEnroll: () => void
  onMyData: () => void
  enrolling: boolean
}

/** Live-Kamerabild (gespiegelt) mit HUD-Rahmen um erkannte Gesichter. */
export function CameraPanel({ attachVideo, state, error, enabled, setEnabled, faces, faceMs, presence, onEnroll, onMyData, enrolling }: Props) {
  const on = state === 'on'
  return (
    <section className="panel camera-panel">
      <header className="panel-head">
        <h2>Kamera</h2>
        <div className="panel-tools">
          {on && <span className="live-badge">● LIVE</span>}
          <button className="chip-button" onClick={() => setEnabled(!enabled)}>
            {enabled ? 'Ausschalten' : 'Einschalten'}
          </button>
        </div>
      </header>
      <div className={`camera-view ${on ? 'on' : ''}`}>
        <video ref={attachVideo} muted playsInline className="camera-video" />
        {on && (
          <svg className="face-overlay" viewBox="0 0 100 100" preserveAspectRatio="none">
            {faces.map((f, i) => {
              // Video ist gespiegelt dargestellt → x spiegeln
              const x = (1 - f.x - f.w) * 100
              const y = f.y * 100
              const w = f.w * 100
              const h = f.h * 100
              const c = Math.min(w, h) * 0.25
              const cls = f.known ? 'face known' : 'face'
              return (
                <g key={i} className={cls}>
                  <path
                    d={`M${x},${y + c} V${y} H${x + c} M${x + w - c},${y} H${x + w} V${y + c} M${x + w},${y + h - c} V${y + h} H${x + w - c} M${x + c},${y + h} H${x} V${y + h - c}`}
                    vectorEffect="non-scaling-stroke"
                  />
                </g>
              )
            })}
          </svg>
        )}
        {on &&
          faces.map((f, i) => (
            <span
              key={i}
              className={`face-label ${f.known ? 'known' : ''}`}
              style={{ left: `${(1 - f.x - f.w) * 100}%`, top: `${(f.y + f.h) * 100}%` }}
            >
              {f.label}
            </span>
          ))}
        {on && <div className="camera-scan" />}
        {!on && (
          <div className="camera-placeholder">
            {state === 'starting' && 'Kamera startet …'}
            {state === 'off' && 'Kamera aus'}
            {state === 'error' && `Kamera nicht verfügbar: ${error ?? ''}`}
          </div>
        )}
      </div>
      <footer className="camera-foot">
        <span className={`presence ${presence.present ? (presence.known ? 'known' : 'guest') : ''}`}>
          {presence.present ? (presence.known ? presence.label : 'Gast · es wird nichts gespeichert') : 'Niemand im Bild'}
        </span>
        <span className="camera-foot-right">
          {on && faceMs !== null && <span className="mono dim">{faceMs} ms</span>}
          {presence.present && !presence.known && !enrolling && (
            <button className="chip-button accent" onClick={onEnroll}>
              Lern mich kennen
            </button>
          )}
          {presence.present && presence.known && (
            <button className="chip-button accent" onClick={onMyData}>
              Meine Daten
            </button>
          )}
        </span>
      </footer>
    </section>
  )
}
