import { useCallback, useEffect, useState } from 'react'
import { formatDate } from '../components/MyDataPanel'
import type { AdminApi, PersonDetail, PersonSummary } from './api'

const TYPE_LABEL: Record<string, string> = {
  fakt: 'Fakt',
  notiz: 'Notiz',
  gespraechszusammenfassung: 'Gespräch'
}

/** Alle Personen mit Einwilligung und ihr Gedächtnis: ansehen, bearbeiten, löschen. */
export function MemoryAdmin({ api }: { api: AdminApi }) {
  const [persons, setPersons] = useState<PersonSummary[]>([])
  const [selected, setSelected] = useState<PersonDetail | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [newNote, setNewNote] = useState('')
  const [edit, setEdit] = useState<{ name: string; role: string } | null>(null)
  const [confirmDelete, setConfirmDelete] = useState(false)

  const reload = useCallback(async () => {
    try {
      setPersons(await api.persons())
      setError(null)
    } catch (e) {
      setError((e as Error).message)
    }
  }, [api])

  const open = useCallback(
    async (id: number) => {
      try {
        setSelected(await api.person(id))
        setEdit(null)
        setConfirmDelete(false)
      } catch (e) {
        setError((e as Error).message)
      }
    },
    [api]
  )

  useEffect(() => {
    void reload()
  }, [reload])

  const act = async (fn: () => Promise<unknown>, after?: () => Promise<void>) => {
    try {
      await fn()
      await (after ?? (async () => {}))()
      await reload()
    } catch (e) {
      setError((e as Error).message)
    }
  }

  return (
    <div className="memory-admin">
      <div className="person-list">
        <p className="section-title">Personen ({persons.length})</p>
        {persons.length === 0 && <p className="dim">Noch niemand. Personen kommen über „Lern mich kennen“ dazu – nur mit Einwilligung.</p>}
        {persons.map((p) => (
          <button key={p.id} className={`person-row ${selected?.person.id === p.id ? 'active' : ''}`} onClick={() => void open(p.id)}>
            <span className="person-name">{p.name}</span>
            <span className="dim small">{p.role || '–'}</span>
            <span className="dim mono small">
              {p.memories} Erinnerungen · {p.faceVectors} Vektoren
            </span>
          </button>
        ))}
      </div>

      <div className="person-detail">
        {error && <p className="form-error">{error}</p>}
        {!selected && <p className="dim">Person auswählen.</p>}
        {selected && (
          <>
            <header className="detail-head">
              {edit ? (
                <div className="inline">
                  <input value={edit.name} onChange={(e) => setEdit({ ...edit, name: e.target.value })} placeholder="Name" />
                  <input value={edit.role} onChange={(e) => setEdit({ ...edit, role: e.target.value })} placeholder="Rolle" />
                  <button
                    className="chip-button"
                    onClick={() =>
                      void act(
                        () => api.updatePerson(selected.person.id, edit.name, edit.role),
                        () => open(selected.person.id)
                      )
                    }
                  >
                    Speichern
                  </button>
                </div>
              ) : (
                <>
                  <h3>
                    {selected.person.name} <span className="dim">{selected.person.role}</span>
                  </h3>
                  <button className="chip-button" onClick={() => setEdit({ name: selected.person.name, role: selected.person.role ?? '' })}>
                    Bearbeiten
                  </button>
                </>
              )}
            </header>
            <dl className="facts">
              <dt>Angelegt</dt>
              <dd>{formatDate(selected.person.createdAt)}</dd>
              <dt>Einwilligung</dt>
              <dd>
                {selected.consents.map((c) => (
                  <span key={c.timestamp}>
                    {formatDate(c.timestamp)} – Antwort „{c.answer}“ (Hinweistext v{c.noticeVersion})
                  </span>
                ))}
              </dd>
              <dt>Gesichtsmerkmale</dt>
              <dd>{selected.faceVectors} Zahlenvektoren</dd>
              <dt>Gespräche</dt>
              <dd>{selected.conversations.length}</dd>
            </dl>

            <p className="section-title">Erinnerungen ({selected.memories.length})</p>
            <div className="memory-list">
              {selected.memories.map((m) => (
                <div key={m.id} className="memory-item">
                  <span className={`tag tag-${m.type}`}>{TYPE_LABEL[m.type] ?? m.type}</span>
                  <span className="memory-text">{m.text}</span>
                  <span className="dim mono small">{formatDate(m.createdAt)}</span>
                  <button className="chip-button" onClick={() => void act(() => api.deleteMemory(m.id), () => open(selected.person.id))}>
                    Löschen
                  </button>
                </div>
              ))}
            </div>
            <div className="inline add-note">
              <input value={newNote} onChange={(e) => setNewNote(e.target.value)} placeholder="Notiz hinzufügen …" />
              <button
                className="chip-button"
                disabled={!newNote.trim()}
                onClick={() =>
                  void act(
                    () => api.addMemory(selected.person.id, 'notiz', newNote.trim()),
                    async () => {
                      setNewNote('')
                      await open(selected.person.id)
                    }
                  )
                }
              >
                Hinzufügen
              </button>
            </div>

            <div className="danger-zone">
              {confirmDelete ? (
                <>
                  <span>Wirklich alles über {selected.person.name} löschen?</span>
                  <button
                    className="neon-button danger"
                    onClick={() =>
                      void act(
                        () => api.deletePerson(selected.person.id),
                        async () => setSelected(null)
                      )
                    }
                  >
                    Endgültig löschen
                  </button>
                  <button className="chip-button" onClick={() => setConfirmDelete(false)}>
                    Abbrechen
                  </button>
                </>
              ) : (
                <button className="neon-button danger" onClick={() => setConfirmDelete(true)}>
                  Person vollständig löschen
                </button>
              )}
            </div>
          </>
        )}
      </div>
    </div>
  )
}
