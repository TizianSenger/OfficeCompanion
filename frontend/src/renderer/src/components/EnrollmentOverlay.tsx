import type { EnrollmentMessage } from '../ws/protocol'

interface Props {
  enrollment: EnrollmentMessage
  onConsent: (yes: boolean) => void
  onCancel: () => void
}

const STEPS: { key: EnrollmentMessage['stage'][]; label: string }[] = [
  { key: ['consent'], label: 'Einwilligung' },
  { key: ['name', 'confirm_name'], label: 'Name' },
  { key: ['role'], label: 'Rolle' },
  { key: ['capture'], label: 'Gesicht' }
]

function arrowFor(instruction: string | null): string {
  if (!instruction) return '◉'
  if (instruction.includes('links')) return '←'
  if (instruction.includes('rechts')) return '→'
  if (instruction.includes('oben')) return '↑'
  if (instruction.includes('unten')) return '↓'
  return '◉'
}

/** Führt durch das Kennenlernen: Hinweistext, Ja/Nein, Name, Rolle, Gesichtsaufnahme. */
export function EnrollmentOverlay({ enrollment: e, onConsent, onCancel }: Props) {
  const current = STEPS.findIndex((s) => s.key.includes(e.stage))
  const finished = e.stage === 'done' || e.stage === 'aborted'

  return (
    <div className="overlay">
      <div className="panel enroll-panel">
        <header className="panel-head">
          <h2>Kennenlernen</h2>
          {!finished && (
            <button className="chip-button" onClick={onCancel}>
              Abbrechen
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
            <p className="dim">Du kannst auch einfach „Ja“ oder „Nein“ sagen. Nur ein eindeutiges Ja zählt.</p>
            <div className="enroll-actions">
              <button className="neon-button" onClick={() => onConsent(true)}>
                Ja, einverstanden
              </button>
              <button className="neon-button danger" onClick={() => onConsent(false)}>
                Nein
              </button>
            </div>
          </>
        )}

        {(e.stage === 'name' || e.stage === 'confirm_name') && (
          <div className="enroll-ask">
            <p className="enroll-big">{e.stage === 'name' ? 'Wie heißt du?' : `„${e.name}“ – stimmt das?`}</p>
            <p className="dim">Sag es einfach – oder tippe es unten ins Nachrichtenfeld.</p>
          </div>
        )}

        {e.stage === 'role' && (
          <div className="enroll-ask">
            <p className="enroll-big">Was ist deine Rolle hier im Büro?</p>
            <p className="dim">Zum Beispiel „Entwicklerin“ oder „Teamleiter Vertrieb“.</p>
          </div>
        )}

        {e.stage === 'capture' && (
          <div className="enroll-capture">
            <div className="enroll-arrow">{arrowFor(e.instruction)}</div>
            <p className="enroll-big">{e.instruction}</p>
            <div className="progress">
              <div className="progress-bar" style={{ width: `${(e.progress / Math.max(1, e.total)) * 100}%` }} />
            </div>
            <p className="dim mono">
              {e.progress} / {e.total} Aufnahmen · es werden keine Fotos gespeichert
            </p>
          </div>
        )}

        {e.stage === 'done' && (
          <div className="enroll-ask">
            <p className="enroll-big ok">Willkommen, {e.name}!</p>
            <p className="dim">Ab jetzt erkenne ich dich wieder. Mit „Vergiss mich“ löschst du jederzeit alles.</p>
          </div>
        )}

        {e.stage === 'aborted' && (
          <div className="enroll-ask">
            <p className="enroll-big">Abgebrochen</p>
            <p className="dim">Es wurde nichts gespeichert.</p>
          </div>
        )}
      </div>
    </div>
  )
}
