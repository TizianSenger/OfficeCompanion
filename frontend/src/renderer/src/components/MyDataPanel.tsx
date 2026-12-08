import type { MyDataMessage } from '../ws/protocol'

interface Props {
  data: MyDataMessage
  onDelete: (id: number) => void
  onForget: () => void
  onClose: () => void
}

export const TYPE_LABEL: Record<string, string> = {
  fakt: 'Fact',
  notiz: 'Note',
  gespraechszusammenfassung: 'Conversation'
}

export const formatDate = (iso: string | null | undefined) =>
  iso ? new Date(iso).toLocaleString('en-GB', { dateStyle: 'medium', timeStyle: 'short' }) : '–'

/** Everything stored about the currently recognized person – with deletion of individual entries. */
export function MyDataPanel({ data, onDelete, onForget, onClose }: Props) {
  return (
    <div className="overlay" onClick={onClose}>
      <div className="panel mydata-panel" onClick={(e) => e.stopPropagation()}>
        <header className="panel-head">
          <h2>My data</h2>
          <button className="chip-button" onClick={onClose}>
            Close
          </button>
        </header>

        <dl className="facts">
          <dt>Name</dt>
          <dd>{data.name}</dd>
          <dt>Role</dt>
          <dd>{data.role || '–'}</dd>
          <dt>Consent</dt>
          <dd>
            {formatDate(data.consentAt)} {data.noticeVersion && <span className="dim">(notice v{data.noticeVersion})</span>}
          </dd>
          <dt>Face features</dt>
          <dd>{data.faceVectors} number vectors – no photos</dd>
          <dt>Conversations</dt>
          <dd>{data.conversations}</dd>
        </dl>

        <h3 className="section-title">Memories ({data.memories.length})</h3>
        <div className="memory-list">
          {data.memories.length === 0 && <p className="dim">No memories yet.</p>}
          {data.memories.map((m) => (
            <div key={m.id} className="memory-item">
              <span className={`tag tag-${m.type}`}>{TYPE_LABEL[m.type] ?? m.type}</span>
              <span className="memory-text">{m.text}</span>
              <span className="dim mono small">{formatDate(m.createdAt)}</span>
              <button className="chip-button" onClick={() => onDelete(m.id)} title="Delete">
                Delete
              </button>
            </div>
          ))}
        </div>

        <footer className="mydata-foot">
          <button className="neon-button danger" onClick={onForget}>
            Forget me – delete everything
          </button>
          <span className="dim">I'll ask once more to be sure.</span>
        </footer>
      </div>
    </div>
  )
}
