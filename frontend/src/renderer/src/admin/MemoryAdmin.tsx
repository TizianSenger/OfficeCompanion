import { useCallback, useEffect, useState } from 'react'
import { formatDate, TYPE_LABEL } from '../components/MyDataPanel'
import type { AdminApi, PersonDetail, PersonSummary } from './api'

/** Everyone who agreed, and their memory: view, edit, delete. */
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
        <p className="section-title">People ({persons.length})</p>
        {persons.length === 0 && <p className="dim">Nobody yet. People are added via “Get to know me” – only with their consent.</p>}
        {persons.map((p) => (
          <button key={p.id} className={`person-row ${selected?.person.id === p.id ? 'active' : ''}`} onClick={() => void open(p.id)}>
            <span className="person-name">{p.name}</span>
            <span className="dim small">{p.role || '–'}</span>
            <span className="dim mono small">
              {p.memories} memories · {p.faceVectors} vectors
            </span>
          </button>
        ))}
      </div>

      <div className="person-detail">
        {error && <p className="form-error">{error}</p>}
        {!selected && <p className="dim">Select a person.</p>}
        {selected && (
          <>
            <header className="detail-head">
              {edit ? (
                <div className="inline">
                  <input value={edit.name} onChange={(e) => setEdit({ ...edit, name: e.target.value })} placeholder="Name" />
                  <input value={edit.role} onChange={(e) => setEdit({ ...edit, role: e.target.value })} placeholder="Role" />
                  <button
                    className="chip-button"
                    onClick={() =>
                      void act(
                        () => api.updatePerson(selected.person.id, edit.name, edit.role),
                        () => open(selected.person.id)
                      )
                    }
                  >
                    Save
                  </button>
                </div>
              ) : (
                <>
                  <h3>
                    {selected.person.name} <span className="dim">{selected.person.role}</span>
                  </h3>
                  <button className="chip-button" onClick={() => setEdit({ name: selected.person.name, role: selected.person.role ?? '' })}>
                    Edit
                  </button>
                </>
              )}
            </header>
            <dl className="facts">
              <dt>Created</dt>
              <dd>{formatDate(selected.person.createdAt)}</dd>
              <dt>Consent</dt>
              <dd>
                {selected.consents.map((c) => (
                  <span key={c.timestamp}>
                    {formatDate(c.timestamp)} – answer “{c.answer}” (notice v{c.noticeVersion})
                  </span>
                ))}
              </dd>
              <dt>Face features</dt>
              <dd>{selected.faceVectors} number vectors</dd>
              <dt>Conversations</dt>
              <dd>{selected.conversations.length}</dd>
            </dl>

            <p className="section-title">Memories ({selected.memories.length})</p>
            <div className="memory-list">
              {selected.memories.map((m) => (
                <div key={m.id} className="memory-item">
                  <span className={`tag tag-${m.type}`}>{TYPE_LABEL[m.type] ?? m.type}</span>
                  <span className="memory-text">{m.text}</span>
                  <span className="dim mono small">{formatDate(m.createdAt)}</span>
                  <button className="chip-button" onClick={() => void act(() => api.deleteMemory(m.id), () => open(selected.person.id))}>
                    Delete
                  </button>
                </div>
              ))}
            </div>
            <div className="inline add-note">
              <input value={newNote} onChange={(e) => setNewNote(e.target.value)} placeholder="Add a note …" />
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
                Add
              </button>
            </div>

            <div className="danger-zone">
              {confirmDelete ? (
                <>
                  <span>Really delete everything about {selected.person.name}?</span>
                  <button
                    className="neon-button danger"
                    onClick={() =>
                      void act(
                        () => api.deletePerson(selected.person.id),
                        async () => setSelected(null)
                      )
                    }
                  >
                    Delete permanently
                  </button>
                  <button className="chip-button" onClick={() => setConfirmDelete(false)}>
                    Cancel
                  </button>
                </>
              ) : (
                <button className="neon-button danger" onClick={() => setConfirmDelete(true)}>
                  Delete person completely
                </button>
              )}
            </div>
          </>
        )}
      </div>
    </div>
  )
}
