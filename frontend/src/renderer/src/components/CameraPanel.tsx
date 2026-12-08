import type { CameraDevice, CameraState } from '../camera/useCamera'
import type { PresenceInfo } from '../useAssistant'
import type { FaceBox } from '../ws/protocol'
import { FaceOverlay } from './FaceOverlay'

interface Props {
  attachVideo: (el: HTMLVideoElement | null) => void
  state: CameraState
  error: string | null
  enabled: boolean
  setEnabled: (on: boolean) => void
  faces: FaceBox[]
  faceMs: number | null
  fps: number
  presence: PresenceInfo
  onEnroll: () => void
  onMyData: () => void
  enrolling: boolean
  devices: CameraDevice[]
  activeId: string | null
  onSelectDevice: (id: string) => void
  /** Demo mode: simulated visitor instead of the camera; what the visitor is saying right now */
  demo?: { visitorLine: string | null }
}

/** Live camera image (mirrored) with a HUD around detected faces. */
export function CameraPanel(props: Props) {
  const { attachVideo, state, error, enabled, setEnabled, faces, faceMs, fps, presence, onEnroll, onMyData, enrolling } = props
  const { devices, activeId, onSelectDevice, demo } = props
  const on = state === 'on'
  return (
    <section className="panel camera-panel">
      <header className="panel-head">
        <h2>Camera</h2>
        <div className="panel-tools">
          {on && !demo && <span className="live-badge">● LIVE</span>}
          {demo && <span className="live-badge demo-badge">● SIMULATED</span>}
          {!demo && enabled && devices.length > 1 && (
            <select
              className="camera-select"
              title="Camera"
              value={activeId ?? ''}
              onChange={(e) => onSelectDevice(e.target.value)}
            >
              {devices.map((d) => (
                <option key={d.id} value={d.id}>
                  {d.label}
                </option>
              ))}
            </select>
          )}
          {!demo && (
            <button className="chip-button" onClick={() => setEnabled(!enabled)}>
              {enabled ? 'Turn off' : 'Turn on'}
            </button>
          )}
        </div>
      </header>
      <div className={`camera-view ${on ? 'on' : ''} ${demo ? 'demo' : ''}`}>
        <video ref={attachVideo} muted playsInline className="camera-video" />
        {demo && <div className="demo-camera-label mono">Simulated visitor · no real face, no photo</div>}
        {on && <FaceOverlay faces={faces} />}
        {on && <div className="camera-scan" />}
        {demo?.visitorLine && <div className="visitor-line">“{demo.visitorLine}”</div>}
        {!on && (
          <div className="camera-placeholder">
            {state === 'starting' && 'Starting camera …'}
            {state === 'off' && 'Camera off'}
            {state === 'none' && 'No camera connected – talk to me anyway. The camera starts as soon as one is plugged in.'}
            {state === 'error' && `Camera not available: ${error ?? ''} – trying again …`}
          </div>
        )}
      </div>
      <footer className="camera-foot">
        <span className={`presence ${presence.present ? (presence.known ? 'known' : 'guest') : ''}`}>
          {presence.present ? (presence.known ? presence.label : 'Guest · nothing is stored') : 'Nobody in view'}
        </span>
        <span className="camera-foot-right">
          {on && !demo && faceMs !== null && (
            <span className="mono dim" title="Face analysis per frame / analysed frames per second">
              {faceMs} ms · {fps} fps
            </span>
          )}
          {presence.present && !presence.known && !enrolling && (
            <button className="chip-button accent" onClick={onEnroll}>
              Get to know me
            </button>
          )}
          {presence.present && presence.known && (
            <button className="chip-button accent" onClick={onMyData}>
              My data
            </button>
          )}
        </span>
      </footer>
    </section>
  )
}
