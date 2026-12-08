import { useEffect, useMemo, useRef, useState, type FormEvent } from 'react'
import { SettingsView } from './admin/SettingsView'
import { BootScreen, useBootStatus } from './BootScreen'
import { AiCore, type CoreMode } from './components/AiCore'
import { CameraPanel } from './components/CameraPanel'
import { EnrollmentOverlay } from './components/EnrollmentOverlay'
import { MyDataPanel } from './components/MyDataPanel'
import { Starfield } from './components/Starfield'
import { useAssistant } from './useAssistant'
import type { Activity, DialogState, ServiceStatus } from './ws/protocol'

const ACTIVITY_LABEL: Record<Activity, string> = {
  IDLE: 'Bereit',
  LISTENING: 'Hört zu',
  THINKING: 'Denkt nach',
  SPEAKING: 'Spricht'
}

const DIALOG_LABEL: Record<DialogState, string> = {
  IDLE: 'Wartet',
  GREETING: 'Begrüßung',
  CONVERSATION: 'Im Gespräch',
  ENROLLMENT: 'Kennenlernen',
  FORGET: 'Vergessen'
}

const SERVICE_LABEL: Record<ServiceStatus['name'], string> = {
  llm: 'Sprachmodell',
  stt: 'Spracherkennung',
  tts: 'Sprachausgabe',
  face: 'Gesichtserkennung'
}

export function App() {
  const bootStatus = useBootStatus()
  return (
    <>
      <Starfield />
      <div className="grid-floor" />
      <div className="scanlines" />
      {bootStatus.phase === 'ready' ? <Terminal /> : <BootScreen status={bootStatus} />}
    </>
  )
}

function Clock() {
  const [now, setNow] = useState(() => new Date())
  useEffect(() => {
    const id = window.setInterval(() => setNow(new Date()), 1000)
    return () => window.clearInterval(id)
  }, [])
  return (
    <span className="clock mono">
      {now.toLocaleDateString('de-DE', { weekday: 'short', day: '2-digit', month: '2-digit' })}{' '}
      {now.toLocaleTimeString('de-DE', { hour: '2-digit', minute: '2-digit' })}
    </span>
  )
}

function Terminal() {
  const a = useAssistant()
  const [input, setInput] = useState('')
  const [settingsOpen, setSettingsOpen] = useState(false)
  const chatEnd = useRef<HTMLDivElement>(null)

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

  const cameraOn = a.camera.state === 'on'
  const micOn = a.micState === 'on' && !a.micMuted
  const busy = a.activity === 'THINKING' || a.activity === 'SPEAKING' || a.playing
  const mode: CoreMode = a.connection !== 'open' ? 'OFFLINE' : a.activity

  // Die KI schaut zum Hauptgesicht (Bild ist gespiegelt dargestellt)
  const primary = a.faces[0]
  const gaze = useMemo(
    () => (primary ? { x: (0.5 - (primary.x + primary.w / 2)) * 2, y: (primary.y + primary.h / 2 - 0.5) * 2 } : null),
    [primary]
  )

  // Untertitel: letzte Äußerung bzw. Antwort
  const lastAssistant = [...a.chat].reverse().find((m) => m.role === 'assistant')
  const lastUser = [...a.chat].reverse().find((m) => m.role === 'user')
  const caption = a.activity === 'SPEAKING' || a.activity === 'IDLE' ? lastAssistant?.text : lastUser?.text

  return (
    <div className="app">
      <header className="topbar">
        <div className="brand">
          <span className="brand-mark" />
          <h1 className="glitch" data-text="OFFICE//COMPANION">
            OFFICE<span>//</span>COMPANION
          </h1>
        </div>
        <div className="topbar-right">
          <span className={`indicator ${micOn ? 'mic-on' : 'off'}`}>
            <span className="dot" />
            {micOn ? 'Mikrofon aktiv' : a.micMuted ? 'Mikrofon stumm' : 'Mikrofon aus'}
          </span>
          <span className={`indicator ${cameraOn ? 'camera-on' : 'off'}`}>
            <span className="dot" />
            {cameraOn ? 'Kamera aktiv' : 'Kamera aus'}
          </span>
          <span className={`indicator link ${a.connection}`}>
            <span className="dot" />
            {a.connection === 'open' ? 'Verbunden' : a.connection === 'connecting' ? 'Verbinde …' : 'Offline'}
          </span>
          <Clock />
          <button className="icon-button" title="Einstellungen" onClick={() => setSettingsOpen(true)}>
            ⚙
          </button>
        </div>
      </header>

      <main className="layout">
        <section className="stage">
          <AiCore mode={mode} gaze={gaze} />
          <div className={`stage-status activity-${a.activity.toLowerCase()}`}>
            <span className="status-label">{a.connection === 'open' ? ACTIVITY_LABEL[a.activity] : 'Offline'}</span>
            <span className="status-sub mono">
              {a.presence.present ? (a.presence.known ? a.presence.label : 'Gast erkannt') : 'Niemand im Bild'} ·{' '}
              {DIALOG_LABEL[a.dialogState]}
            </span>
          </div>
          <p className="caption">{caption ?? 'Sprich mich einfach an.'}</p>
          <div className="stage-actions">
            {busy && (
              <button className="neon-button danger" onClick={a.cancel}>
                Stopp
              </button>
            )}
            <button className="neon-button" onClick={a.toggleMute} disabled={a.micState !== 'on'}>
              {a.micMuted ? 'Mikrofon an' : 'Stumm'}
            </button>
          </div>
          {a.services
            .filter((s) => s.state === 'ERROR' && (s.name === 'llm' || s.name === 'stt' || s.name === 'tts'))
            .map((s) => (
              <div key={s.name} className="warning service-warning">
                {SERVICE_LABEL[s.name]}: {s.detail}{' '}
                {s.name === 'llm' && (
                  <button className="chip-button" onClick={() => setSettingsOpen(true)}>
                    Modell wählen
                  </button>
                )}
              </div>
            ))}
          {a.micState === 'error' && (
            <div className="warning">
              Mikrofon nicht verfügbar: {a.micError}{' '}
              <button className="chip-button" onClick={() => void a.retryMic()}>
                Erneut
              </button>
            </div>
          )}
        </section>

        <aside className="side">
          <CameraPanel
            attachVideo={a.camera.attachVideo}
            state={a.camera.state}
            error={a.camera.error}
            enabled={a.camera.enabled}
            setEnabled={a.camera.setEnabled}
            faces={a.faces}
            faceMs={a.faceMs}
            presence={a.presence}
            onEnroll={a.startEnrollment}
            onMyData={a.requestMyData}
            enrolling={a.enrollment !== null}
          />

          <section className="panel chat-panel">
            <header className="panel-head">
              <h2>Verlauf</h2>
              <button className="chip-button" onClick={a.reset}>
                Zurücksetzen
              </button>
            </header>
            <div className="chat">
              {a.chat.length === 0 && <p className="dim">Noch nichts gesagt.</p>}
              {a.chat.map((m) => (
                <div key={m.id} className={`bubble ${m.role}${m.superseded ? ' superseded' : ''}`}>
                  {m.text}
                </div>
              ))}
              <div ref={chatEnd} />
            </div>
            <form className="input-row" onSubmit={onSubmit}>
              <input
                value={input}
                onChange={(e) => setInput(e.target.value)}
                placeholder="Nachricht tippen …"
                disabled={a.connection !== 'open'}
              />
              <button type="submit" className="neon-button" disabled={a.connection !== 'open' || !input.trim()}>
                Senden
              </button>
            </form>
          </section>
        </aside>
      </main>

      {a.enrollment && <EnrollmentOverlay enrollment={a.enrollment} onConsent={a.answerConsent} onCancel={a.cancelEnrollment} />}
      {a.myData && a.presence.known && (
        <MyDataPanel data={a.myData} onDelete={a.deleteMyMemory} onForget={a.forgetMe} onClose={a.closeMyData} />
      )}
      {settingsOpen && <SettingsView onClose={() => setSettingsOpen(false)} />}

      <footer className="statusbar">
        <div className="services">
          {a.services.map((s) => (
            <span key={s.name} className={`service ${s.state.toLowerCase()}`} title={s.detail} onClick={() => s.state === 'ERROR' && setSettingsOpen(true)}>
              <span className="dot" />
              {SERVICE_LABEL[s.name] ?? s.name}
            </span>
          ))}
        </div>
        <div className="statusbar-right">
          {a.metrics && (
            <span className="mono dim" title="Ab Eingang der Äußerung im Backend">
              STT {a.metrics.sttMs ?? '–'} · LLM {a.metrics.llmFirstTokenMs ?? '–'} · Audio {a.metrics.firstAudioMs ?? '–'} ms
            </span>
          )}
          <label className="toggle">
            <input type="checkbox" checked={a.bargeIn} onChange={(e) => a.setBargeIn(e.target.checked)} />
            <span className="toggle-track" />
            Unterbrechen erlauben
          </label>
        </div>
      </footer>
    </div>
  )
}
