import { useEffect, useMemo, useRef, useState } from 'react'
import { SettingsView } from './admin/SettingsView'
import { BootScreen, useBootStatus } from './BootScreen'
import { AiCore, type CoreMode } from './components/AiCore'
import { CameraPanel } from './components/CameraPanel'
import { EnrollmentOverlay } from './components/EnrollmentOverlay'
import { MyDataPanel } from './components/MyDataPanel'
import { Starfield } from './components/Starfield'
import { StagePanel } from './components/stage/StagePanel'
import { useAssistant } from './useAssistant'
import type { Activity, DialogState, ServiceStatus } from './ws/protocol'

const ACTIVITY_LABEL: Record<Activity, string> = {
  IDLE: 'Ready',
  LISTENING: 'Listening',
  THINKING: 'Thinking',
  SPEAKING: 'Speaking'
}

const DIALOG_LABEL: Record<DialogState, string> = {
  IDLE: 'Waiting',
  GREETING: 'Greeting',
  CONVERSATION: 'In conversation',
  ENROLLMENT: 'Getting to know',
  FORGET: 'Forgetting'
}

const SERVICE_LABEL: Record<ServiceStatus['name'], string> = {
  llm: 'Language model',
  stt: 'Speech recognition',
  tts: 'Speech output',
  face: 'Face recognition'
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
      {now.toLocaleDateString('en-GB', { weekday: 'short', day: '2-digit', month: 'short' })}{' '}
      {now.toLocaleTimeString('en-GB', { hour: '2-digit', minute: '2-digit' })}
    </span>
  )
}

function QuitDialog({ onCancel }: { onCancel: () => void }) {
  return (
    <div className="overlay" onClick={onCancel}>
      <div className="panel quit-panel" onClick={(e) => e.stopPropagation()}>
        <header className="panel-head">
          <h2>Shut down</h2>
        </header>
        <p>Close OfficeCompanion? Speech recognition, speech output and face recognition are stopped as well.</p>
        <div className="enroll-actions">
          <button className="neon-button danger" onClick={() => void window.officeCompanion?.app.quit()}>
            Shut down
          </button>
          <button className="neon-button" onClick={onCancel}>
            Cancel
          </button>
        </div>
      </div>
    </div>
  )
}

function Terminal() {
  const a = useAssistant()
  const [settingsOpen, setSettingsOpen] = useState(false)
  const [quitOpen, setQuitOpen] = useState(false)
  const chatEnd = useRef<HTMLDivElement>(null)

  useEffect(() => {
    chatEnd.current?.scrollIntoView({ behavior: 'smooth' })
  }, [a.chat])

  const cameraOn = a.camera.state === 'on'
  const micOn = a.micState === 'on' && !a.micMuted
  const busy = a.activity === 'THINKING' || a.activity === 'SPEAKING' || a.playing
  const mode: CoreMode = a.connection !== 'open' ? 'OFFLINE' : a.activity

  // The AI turns towards the main face (the video is shown mirrored)
  const primary = a.faces[0]
  const gaze = useMemo(
    () => (primary ? { x: (0.5 - (primary.x + primary.w / 2)) * 2, y: (primary.y + primary.h / 2 - 0.5) * 2 } : null),
    [primary]
  )

  // Caption: last utterance or answer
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
          {a.demo.active ? (
            <span className="indicator demo-indicator" title="Started with start.bat -Demo">
              <span className="dot" />
              Demo mode · simulated visitor
            </span>
          ) : (
            <>
              <span className={`indicator ${micOn ? 'mic-on' : 'off'}`}>
                <span className="dot" />
                {micOn ? 'Microphone on' : a.micMuted ? 'Microphone muted' : 'Microphone off'}
              </span>
              <span className={`indicator ${cameraOn ? 'camera-on' : 'off'}`}>
                <span className="dot" />
                {cameraOn ? 'Camera active' : a.camera.state === 'none' ? 'No camera' : 'Camera off'}
              </span>
            </>
          )}
          <span className={`indicator link ${a.connection}`}>
            <span className="dot" />
            {a.connection === 'open' ? 'Connected' : a.connection === 'connecting' ? 'Connecting …' : 'Offline'}
          </span>
          <Clock />
          <button className="icon-button" title="Settings" onClick={() => setSettingsOpen(true)}>
            ⚙
          </button>
          <button className="icon-button power" title="Shut down" onClick={() => setQuitOpen(true)}>
            ⏻
          </button>
        </div>
      </header>

      <main className="layout">
        <section className={`stage ${a.stage.length > 0 ? 'with-cards' : ''}`}>
          {a.demo.active && a.demo.caption && (
            <div className="demo-caption">
              <span className="demo-caption-tag mono">DEMO</span>
              {a.demo.caption}
            </div>
          )}
          <AiCore mode={mode} gaze={gaze} />
          <div className={`stage-status activity-${a.activity.toLowerCase()}`}>
            <span className="status-label">{a.connection === 'open' ? ACTIVITY_LABEL[a.activity] : 'Offline'}</span>
            <span className="status-sub mono">
              {a.presence.present ? (a.presence.known ? a.presence.label : 'Guest detected') : 'Nobody in view'} ·{' '}
              {DIALOG_LABEL[a.dialogState]}
            </span>
          </div>
          <p className="caption">{caption ?? 'Just talk to me.'}</p>
          {a.stage.length > 0 && <StagePanel cards={a.stage} onDismiss={a.dismissStage} />}
          <div className="stage-actions">
            {busy && (
              <button className="neon-button danger" onClick={a.cancel}>
                Stop
              </button>
            )}
            {!a.demo.active && (
              <button className="neon-button" onClick={a.toggleMute} disabled={a.micState !== 'on'}>
                {a.micMuted ? 'Unmute' : 'Mute'}
              </button>
            )}
          </div>
          {a.services
            .filter((s) => s.state === 'ERROR' && (s.name === 'llm' || s.name === 'stt' || s.name === 'tts'))
            .map((s) => (
              <div key={s.name} className="warning service-warning">
                {SERVICE_LABEL[s.name]}: {s.detail}{' '}
                {s.name === 'llm' && (
                  <button className="chip-button" onClick={() => setSettingsOpen(true)}>
                    Choose model
                  </button>
                )}
              </div>
            ))}
          {a.micState === 'error' && (
            <div className="warning">
              Microphone not available: {a.micError}{' '}
              <button className="chip-button" onClick={() => void a.retryMic()}>
                Retry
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
            fps={a.camera.fps}
            presence={a.presence}
            onEnroll={a.startEnrollment}
            onMyData={a.requestMyData}
            enrolling={a.enrollment !== null}
            devices={a.camera.devices}
            activeId={a.camera.activeId}
            onSelectDevice={a.camera.selectDevice}
            demo={a.demo.active ? { visitorLine: a.demo.visitorLine } : undefined}
          />

          <section className="panel chat-panel">
            <header className="panel-head">
              <h2>History</h2>
              <button className="chip-button" onClick={a.reset}>
                Reset
              </button>
            </header>
            <div className="chat">
              {a.chat.length === 0 && <p className="dim">Nothing said yet.</p>}
              {a.chat.map((m) => (
                <div key={m.id} className={`bubble ${m.role}${m.superseded ? ' superseded' : ''}`}>
                  {m.text}
                </div>
              ))}
              <div ref={chatEnd} />
            </div>
          </section>
        </aside>
      </main>

      {a.enrollment && (
        <EnrollmentOverlay
          enrollment={a.enrollment}
          onConsent={a.answerConsent}
          onCancel={a.cancelEnrollment}
          demoFaces={a.demo.active ? a.faces : undefined}
        />
      )}
      {a.myData && a.presence.known && (
        <MyDataPanel data={a.myData} onDelete={a.deleteMyMemory} onForget={a.forgetMe} onClose={a.closeMyData} />
      )}
      {settingsOpen && <SettingsView onClose={() => setSettingsOpen(false)} />}
      {quitOpen && <QuitDialog onCancel={() => setQuitOpen(false)} />}

      <footer className="statusbar">
        <div className="services">
          {a.services.map((s) => (
            <span
              key={s.name}
              className={`service ${s.state.toLowerCase()}`}
              title={s.detail}
              onClick={() => s.state === 'ERROR' && setSettingsOpen(true)}
            >
              <span className="dot" />
              {SERVICE_LABEL[s.name] ?? s.name}
            </span>
          ))}
        </div>
        <div className="statusbar-right">
          {a.metrics && (
            <span className="mono dim" title="Measured from when the backend received the utterance">
              STT {a.metrics.sttMs ?? '–'} · LLM {a.metrics.llmFirstTokenMs ?? '–'} · Audio {a.metrics.firstAudioMs ?? '–'} ms
            </span>
          )}
          <label className="toggle">
            <input type="checkbox" checked={a.bargeIn} onChange={(e) => a.setBargeIn(e.target.checked)} />
            <span className="toggle-track" />
            Allow interrupting
          </label>
        </div>
      </footer>
    </div>
  )
}
