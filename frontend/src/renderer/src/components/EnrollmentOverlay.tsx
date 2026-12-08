import type { EnrollmentMessage, FaceBox } from '../ws/protocol'
import { FaceOverlay } from './FaceOverlay'

interface Props {
  enrollment: EnrollmentMessage
  onConsent: (yes: boolean) => void
  onCancel: () => void
  /** Demo mode: show the simulated face during the capture (the camera panel is hidden behind the overlay) */
  demoFaces?: FaceBox[]
}

const STEPS: { key: EnrollmentMessage['stage'][]; label: string }[] = [
  { key: ['consent'], label: 'Consent' },
  { key: ['name', 'confirm_name'], label: 'Name' },
  { key: ['role'], label: 'Role' },
  { key: ['capture'], label: 'Face' }
]

function arrowFor(instruction: string | null): string {
  if (!instruction) return '◉'
  if (instruction.includes('left')) return '←'
  if (instruction.includes('right')) return '→'
  if (instruction.includes('up')) return '↑'
  if (instruction.includes('down')) return '↓'
  return '◉'
}

/** Guides through getting to know someone: notice, yes/no, name, role, face capture. */
export function EnrollmentOverlay({ enrollment: e, onConsent, onCancel, demoFaces }: Props) {
  const current = STEPS.findIndex((s) => s.key.includes(e.stage))
  const finished = e.stage === 'done' || e.stage === 'aborted'

  return (
    <div className="overlay">
      <div className="panel enroll-panel">
        <header className="panel-head">
          <h2>Getting to know you</h2>
          {!finished && (
            <button className="chip-button" onClick={onCancel}>
              Cancel
            </button>
          )}
        </header>

        {!finished && (
          <ol className="enroll-steps">
            {STEPS.map((s, i) => (
              <li key={s.label} className={i < current ? 'done' : i === current ? 'active' : ''}>
                <span>{i + 1}</span>
                {s.label}
              </li>
            ))}
          </ol>
        )}

        {e.stage === 'consent' && (
          <>
            <p className="enroll-notice">{e.notice}</p>
            <p className="dim">You can also simply say “yes” or “no”. Only a clear yes counts.</p>
            <div className="enroll-actions">
              <button className="neon-button" onClick={() => onConsent(true)}>
                Yes, I agree
              </button>
              <button className="neon-button danger" onClick={() => onConsent(false)}>
                No
              </button>
            </div>
          </>
        )}

        {(e.stage === 'name' || e.stage === 'confirm_name') && (
          <div className="enroll-ask">
            <p className="enroll-big">{e.stage === 'name' ? "What's your name?" : `“${e.name}” – is that right?`}</p>
            <p className="dim">Just say it – or type it into the message field below.</p>
          </div>
        )}

        {e.stage === 'role' && (
          <div className="enroll-ask">
            <p className="enroll-big">What's your role here in the office?</p>
            <p className="dim">For example “developer” or “head of sales”.</p>
          </div>
        )}

        {e.stage === 'capture' && (
          <div className="enroll-capture">
            {demoFaces && (
              <div className="camera-view on demo enroll-preview">
                <FaceOverlay faces={demoFaces} />
              </div>
            )}
            <div className="enroll-arrow">{arrowFor(e.instruction)}</div>
            <p className="enroll-big">{e.instruction}</p>
            <div className="progress">
              <div className="progress-bar" style={{ width: `${(e.progress / Math.max(1, e.total)) * 100}%` }} />
            </div>
            <p className="dim mono">
              {e.progress} / {e.total} captures · no photos are stored
            </p>
          </div>
        )}

        {e.stage === 'done' && (
          <div className="enroll-ask">
            <p className="enroll-big ok">Welcome, {e.name}!</p>
            <p className="dim">From now on I'll recognize you. Say “forget me” at any time to delete everything.</p>
          </div>
        )}

        {e.stage === 'aborted' && (
          <div className="enroll-ask">
            <p className="enroll-big">Cancelled</p>
            <p className="dim">Nothing has been stored.</p>
          </div>
        )}
      </div>
    </div>
  )
}
