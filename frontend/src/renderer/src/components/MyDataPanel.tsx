import type { MyDataMessage } from '../ws/protocol'

interface Props {
  data: MyDataMessage
  onDelete: (id: number) => void
  onForget: () => void
  onClose: () => void
}

const TYPE_LABEL: Record<string, string> = {
  fakt: 'Fakt',
  notiz: 'Notiz',
  gespraechszusammenfassung: 'Gespräch'
}

export const formatDate = (iso: string | null | undefined) =>
  iso ? new Date(iso).toLocaleString('de-DE', { dateStyle: 'medium', timeStyle: 'short' }) : '–'

/** Alles, was über die gerade erkannte Person gespeichert ist – mit Löschen einzelner Einträge. */
export function MyDataPanel({ data, onDelete, onForget, onClose }: Props) {
  return (
    <div className="overlay" onClick={onClose}>
      <div className="panel mydata-panel" onClick={(e) => e.stopPropagation()}>
        <header className="panel-head">
          <h2>Meine Daten</h2>
          <button className="chip-button" onClick={onClose}>
            Schließen
          </button>
        </header>

        <dl className="facts">
          <dt>Name</dt>
          <dd>{data.name}</dd>
          <dt>Rolle</dt>
          <dd>{data.role || '–'}</dd>
          <dt>Einwilligung</dt>
          <dd>
            {formatDate(data.consentAt)} {data.noticeVersion && <span className="dim">(Hinweistext v{data.noticeVersion})</span>}
          </dd>
          <dt>Gesichtsmerkmale</dt>
          <dd>{data.faceVectors} Zahlenvektoren – keine Fotos</dd>
          <dt>Gespräche</dt>
          <dd>{data.conversations}</dd>
        </dl>

        <h3 className="section-title">Erinnerungen ({data.memories.length})</h3>
        <div className="memory-list">
          {data.memories.length === 0 && <p className="dim">Noch keine Erinnerungen.</p>}
          {data.memories.map((m) => (
            <div key={m.id} className="memory-item">
              <span className={`tag tag-${m.type}`}>{TYPE_LABEL[m.type] ?? m.type}</span>
              <span className="memory-text">{m.text}</span>
              <span className="dim mono small">{formatDate(m.createdAt)}</span>
              <button className="chip-button" onClick={() => onDelete(m.id)} title="Löschen">
                Löschen
              </button>
            </div>
          ))}
        </div>

        <footer className="mydata-foot">
          <button className="neon-button danger" onClick={onForget}>
            Vergiss mich – alles löschen
          </button>
          <span className="dim">Ich frage zur Sicherheit noch einmal nach.</span>
        </footer>
      </div>
    </div>
  )
}
