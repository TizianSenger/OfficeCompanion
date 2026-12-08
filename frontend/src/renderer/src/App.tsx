import { useEffect, useRef, useState, type FormEvent } from 'react'
import { BootScreen, useBootStatus } from './BootScreen'
import { useAssistant } from './useAssistant'
import type { Activity, ServiceStatus } from './ws/protocol'

const ACTIVITY_LABEL: Record<Activity, string> = {
  IDLE: 'Bereit',
  LISTENING: 'Hört zu …',
  THINKING: 'Denkt nach …',
  SPEAKING: 'Spricht …'
}

const CONNECTION_LABEL = {
  connecting: 'Verbinde …',
  open: 'Backend verbunden',
  closed: 'Backend nicht erreichbar'
} as const

const SERVICE_LABEL: Record<ServiceStatus['name'], string> = {
  llm: 'Sprachmodell',
  stt: 'Spracherkennung',
  tts: 'Sprachausgabe'
}

export function App() {
  const bootStatus = useBootStatus()
  if (bootStatus.phase !== 'ready') return <BootScreen status={bootStatus} />
  return <Terminal />
}

function Terminal() {
  const a = useAssistant()
  const [input, setInput] = useState('')
  const chatEnd = useRef<HTMLDivElement>(null)

  // Kamera wird erst in Schritt 3 eingeschaltet.
  const cameraActive = false

  useEffect(() => {
    chatEnd.current?.scrollIntoView({ behavior: 'smooth' })
  }, [a.chat])

  const onSubmit = (e: FormEvent) => {
    e.preventDefault()
    const text = input.trim()
    if (!text) return
    a.sendText(text)
    setInput('')
  }

  const busy = a.activity === 'THINKING' || a.activity === 'SPEAKING' || a.playing

  return (
    <div className="app">
      <header className="topbar">
        <h1>OfficeCompanion</h1>
        <div className="topbar-right">
          <span className={`indicator ${a.micState === 'on' && !a.micMuted ? 'mic-on' : 'off'}`}>
            <span className="dot" />
            {a.micState === 'on' ? (a.micMuted ? 'Mikrofon stumm' : 'Mikrofon aktiv') : 'Mikrofon aus'}
          </span>
          <span className={`indicator ${cameraActive ? 'camera-on' : 'off'}`}>
            <span className="dot" />
            {cameraActive ? 'Kamera aktiv' : 'Kamera aus'}
          </span>
          <span className={`connection ${a.connection}`}>{CONNECTION_LABEL[a.connection]}</span>
        </div>
      </header>

      <main className="layout">
        <section className="left">
          <div className="camera-view">
            <span>Kamerabild folgt in Schritt 3</span>
          </div>
          <div className="card person">
            <h2>Person</h2>
            <p className="muted">Niemand erkannt</p>
          </div>
          <div className="card services">
            <h2>Dienste</h2>
            {a.services.length === 0 && <p className="muted">–</p>}
            {a.services.map((s) => (
              <div key={s.name} className={`service ${s.state.toLowerCase()}`} title={s.detail}>
                <span className="dot" />
                <span className="service-name">{SERVICE_LABEL[s.name] ?? s.name}</span>
                <span className="service-detail">{s.detail}</span>
              </div>
            ))}
          </div>
        </section>

        <section className="right">
          <div className={`card status activity-${a.activity.toLowerCase()}`}>
            <div>
              <span className="status-label">{ACTIVITY_LABEL[a.activity]}</span>
              <span className="muted status-sub">Dialog: {a.dialogState}</span>
            </div>
            <div className="status-actions">
              {busy && (
                <button className="secondary" onClick={a.cancel}>
                  Stopp
                </button>
              )}
              <button className="secondary" onClick={a.toggleMute} disabled={a.micState !== 'on'}>
                {a.micMuted ? 'Mikrofon an' : 'Stumm'}
              </button>
            </div>
          </div>

          {a.micState === 'error' && (
            <div className="card warning">
              Mikrofon konnte nicht gestartet werden: {a.micError}{' '}
              <button className="secondary" onClick={() => void a.retryMic()}>
                Erneut versuchen
              </button>
            </div>
          )}

          <div className="card chat">
            {a.chat.length === 0 && <p className="muted">Sprich einfach los – oder tippe unten eine Nachricht.</p>}
            {a.chat.map((m) => (
              <div key={m.id} className={`bubble ${m.role}${m.superseded ? ' superseded' : ''}`}>
                {m.text}
              </div>
            ))}
            <div ref={chatEnd} />
          </div>

          <div className="footer-row">
            <label className="toggle">
              <input type="checkbox" checked={a.bargeIn} onChange={(e) => a.setBargeIn(e.target.checked)} />
              Unterbrechen erlauben
            </label>
            {a.metrics && (
              <span className="metrics" title="Ab Eingang der Äußerung im Backend">
                STT {a.metrics.sttMs ?? '–'} ms · LLM {a.metrics.llmFirstTokenMs ?? '–'} ms · erstes Audio{' '}
                {a.metrics.firstAudioMs ?? '–'} ms
              </span>
            )}
            <button className="link" onClick={a.reset}>
              Gespräch zurücksetzen
            </button>
          </div>

          <form className="input-row" onSubmit={onSubmit}>
            <input
              value={input}
              onChange={(e) => setInput(e.target.value)}
              placeholder="Nachricht tippen …"
              disabled={a.connection !== 'open'}
            />
            <button type="submit" disabled={a.connection !== 'open' || !input.trim()}>
              Senden
            </button>
          </form>
        </section>
      </main>
    </div>
  )
}
