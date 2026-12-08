import { useEffect, useMemo, useRef, useState, type FormEvent, type ReactNode } from 'react'
import { AdminApi, type Settings, type TestResult } from './api'
import { MemoryAdmin } from './MemoryAdmin'

type Tab = 'llm' | 'speech' | 'assistant' | 'face' | 'memory' | 'system'

const TABS: { id: Tab; label: string }[] = [
  { id: 'llm', label: 'Sprachmodell' },
  { id: 'speech', label: 'Sprache' },
  { id: 'assistant', label: 'Assistent' },
  { id: 'face', label: 'Gesichtserkennung' },
  { id: 'memory', label: 'Gedächtnis' },
  { id: 'system', label: 'System' }
]

/** Einstellungen und Gedächtnisverwaltung – nur mit Admin-PIN. */
export function SettingsView({ onClose }: { onClose: () => void }) {
  const api = useMemo(() => new AdminApi(), [])
  const [loggedIn, setLoggedIn] = useState(false)

  const close = () => {
    if (api.loggedIn) void api.logout()
    onClose()
  }

  return (
    <div className="overlay settings-overlay">
      <div className="panel settings-panel">
        <header className="panel-head">
          <h2>Einstellungen</h2>
          <button className="chip-button" onClick={close}>
            Schließen
          </button>
        </header>
        {loggedIn ? <SettingsTabs api={api} onLoggedOut={() => setLoggedIn(false)} /> : <PinGate api={api} onOk={() => setLoggedIn(true)} />}
      </div>
    </div>
  )
}

// ---- PIN ---------------------------------------------------------------------------------

function PinGate({ api, onOk }: { api: AdminApi; onOk: () => void }) {
  const [pinSet, setPinSet] = useState<boolean | null>(null)
  const [pin, setPin] = useState('')
  const [repeat, setRepeat] = useState('')
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    api
      .status()
      .then((s) => setPinSet(s.pinSet))
      .catch((e: Error) => setError(e.message))
  }, [api])

  const submit = async (e: FormEvent) => {
    e.preventDefault()
    setError(null)
    try {
      if (pinSet) {
        await api.login(pin)
      } else {
        if (pin !== repeat) {
          setError('Die PINs stimmen nicht überein.')
          return
        }
        await api.setup(pin)
      }
      onOk()
    } catch (err) {
      setError((err as Error).message)
      setPin('')
    }
  }

  if (pinSet === null) return <p className="dim">{error ?? 'Lade …'}</p>
  return (
    <form className="pin-gate" onSubmit={submit}>
      <p className="pin-title">{pinSet ? 'Admin-PIN eingeben' : 'Admin-PIN festlegen'}</p>
      {!pinSet && <p className="dim">Die PIN schützt Einstellungen und das Gedächtnis aller Personen. 4–12 Ziffern.</p>}
      <input
        type="password"
        inputMode="numeric"
        autoFocus
        value={pin}
        onChange={(e) => setPin(e.target.value.replace(/\D/g, ''))}
        placeholder="PIN"
        className="pin-input"
      />
      {!pinSet && (
        <input
          type="password"
          inputMode="numeric"
          value={repeat}
          onChange={(e) => setRepeat(e.target.value.replace(/\D/g, ''))}
          placeholder="PIN wiederholen"
          className="pin-input"
        />
      )}
      {error && <p className="form-error">{error}</p>}
      <button className="neon-button" type="submit" disabled={pin.length < 4}>
        {pinSet ? 'Anmelden' : 'PIN festlegen'}
      </button>
    </form>
  )
}

// ---- Reiter -----------------------------------------------------------------------------------

function SettingsTabs({ api, onLoggedOut }: { api: AdminApi; onLoggedOut: () => void }) {
  const [tab, setTab] = useState<Tab>('llm')
  const [settings, setSettings] = useState<Settings | null>(null)
  const [original, setOriginal] = useState<string>('')
  const [error, setError] = useState<string | null>(null)
  const [saved, setSaved] = useState(false)

  // Nur einmal laden! (onLoggedOut ist bei jedem Rendern eine neue Funktion – als Abhängigkeit würde
  // das die Einstellungen ständig neu laden und Eingaben überschreiben.)
  const onLoggedOutRef = useRef(onLoggedOut)
  onLoggedOutRef.current = onLoggedOut
  useEffect(() => {
    api
      .settings()
      .then((s) => {
        setSettings(s)
        setOriginal(JSON.stringify(s))
      })
      .catch((e: Error) => {
        setError(e.message)
        if (!api.loggedIn) onLoggedOutRef.current()
      })
  }, [api])

  const dirty = settings !== null && JSON.stringify(settings) !== original

  const save = async () => {
    if (!settings) return
    setError(null)
    try {
      await api.saveSettings(settings)
      setOriginal(JSON.stringify(settings))
      setSaved(true)
    } catch (e) {
      setError((e as Error).message)
      if (!api.loggedIn) onLoggedOutRef.current()
    }
  }

  const update = <K extends keyof Settings>(section: K, patch: Partial<Settings[K]>) =>
    setSettings((s) => (s ? { ...s, [section]: { ...s[section], ...patch } } : s))

  return (
    <div className="settings-body">
      <nav className="settings-tabs">
        {TABS.map((t) => (
          <button key={t.id} className={tab === t.id ? 'active' : ''} onClick={() => setTab(t.id)}>
            {t.label}
          </button>
        ))}
      </nav>
      <div className="settings-content">
        {!settings && !error && <p className="dim">Lade …</p>}
        {settings && tab === 'llm' && <LlmTab api={api} s={settings} update={update} />}
        {settings && tab === 'speech' && <SpeechTab s={settings} update={update} />}
        {settings && tab === 'assistant' && <AssistantTab s={settings} update={update} />}
        {settings && tab === 'face' && <FaceTab s={settings} update={update} />}
        {tab === 'memory' && <MemoryAdmin api={api} />}
        {tab === 'system' && <SystemTab api={api} />}

        {tab !== 'memory' && tab !== 'system' && settings && (
          <footer className="settings-foot">
            {error && <p className="form-error">{error}</p>}
            {saved && !dirty && (
              <div className="restart-hint">
                Gespeichert. Die Änderungen gelten nach einem Neustart (neue Modelle oder Stimmen werden dabei geladen).
                <button className="neon-button" onClick={() => void window.officeCompanion?.app.restart()}>
                  Jetzt neu starten
                </button>
              </div>
            )}
            <button className="neon-button" disabled={!dirty} onClick={() => void save()}>
              Speichern
            </button>
          </footer>
        )}
      </div>
    </div>
  )
}

type Update = <K extends keyof Settings>(section: K, patch: Partial<Settings[K]>) => void

function Field({ label, hint, children }: { label: string; hint?: string; children: ReactNode }) {
  return (
    <label className="field">
      <span className="field-label">{label}</span>
      {children}
      {hint && <span className="field-hint">{hint}</span>}
    </label>
  )
}

function Check({ label, checked, onChange }: { label: string; checked: boolean; onChange: (v: boolean) => void }) {
  return (
    <label className="toggle field-check">
      <input type="checkbox" checked={checked} onChange={(e) => onChange(e.target.checked)} />
      <span className="toggle-track" />
      {label}
    </label>
  )
}

const num = (v: string) => (v === '' ? 0 : Number(v))

function LlmTab({ api, s, update }: { api: AdminApi; s: Settings; update: Update }) {
  const [test, setTest] = useState<TestResult | null>(null)
  const [testing, setTesting] = useState(false)
  const [manual, setManual] = useState(false)
  const runTest = async () => {
    setTesting(true)
    try {
      setTest(await api.testLlm(s.llm.provider, s.llm.baseUrl, s.llm.apiKey))
    } catch (e) {
      setTest({ ok: false, message: (e as Error).message, models: [] })
    } finally {
      setTesting(false)
    }
  }
  // Installierte Modelle automatisch laden (und neu, wenn sich Provider oder Adresse ändern)
  useEffect(() => {
    const t = window.setTimeout(() => void runTest(), 500)
    return () => window.clearTimeout(t)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [s.llm.provider, s.llm.baseUrl])

  const models = test?.models ?? []
  const modelPicker = (value: string, onChange: (v: string) => void, purpose: string) =>
    models.length > 0 && !manual ? (
      <select value={value} onChange={(e) => onChange(e.target.value)}>
        {!models.includes(value) && <option value={value}>{value} – nicht installiert!</option>}
        {models.map((m) => (
          <option key={m} value={m}>
            {m}
          </option>
        ))}
      </select>
    ) : (
      <input value={value} onChange={(e) => onChange(e.target.value)} placeholder={purpose} />
    )

  return (
    <div className="form-grid">
      <Field label="Provider" hint="Ollama (empfohlen) oder ein OpenAI-kompatibler Server wie llama.cpp oder LM Studio">
        <select value={s.llm.provider} onChange={(e) => update('llm', { provider: e.target.value as Settings['llm']['provider'] })}>
          <option value="ollama">Ollama</option>
          <option value="openai">OpenAI-kompatibel</option>
        </select>
      </Field>
      <Field label="Adresse" hint="Muss auf diesem Rechner laufen (127.0.0.1 / localhost) – Datenschutz">
        <div className="inline">
          <input value={s.llm.baseUrl} onChange={(e) => update('llm', { baseUrl: e.target.value })} />
          <button className="chip-button" onClick={() => void runTest()} disabled={testing}>
            {testing ? 'Teste …' : 'Verbindung testen'}
          </button>
        </div>
      </Field>
      {test && <p className={test.ok ? 'form-ok' : 'form-error'}>{test.message}</p>}
      <Field
        label="Modell"
        hint="Auswahl aus den installierten Modellen. Neue Modelle installierst du selbst in Ollama (z. B. ollama pull …) – die App lädt nie etwas herunter."
      >
        {modelPicker(s.llm.model, (v) => update('llm', { model: v }), 'z. B. qwen3.6:35b-a3b')}
      </Field>
      <Field label="Embedding-Modell (Gedächtnis)" hint="Für die Suche in Erinnerungen, z. B. bge-m3">
        {modelPicker(s.memory.embeddingModel, (v) => update('memory', { embeddingModel: v }), 'z. B. bge-m3')}
      </Field>
      {models.length > 0 && (
        <button className="chip-button align-start" onClick={() => setManual((m) => !m)}>
          {manual ? 'Aus Liste wählen' : 'Modellnamen manuell eingeben'}
        </button>
      )}
      {s.llm.provider === 'openai' && (
        <Field label="API-Schlüssel (optional)">
          <input type="password" value={s.llm.apiKey} onChange={(e) => update('llm', { apiKey: e.target.value })} />
        </Field>
      )}
      <Field label="Kontextgröße (Tokens)">
        <input type="number" value={s.llm.contextSize} onChange={(e) => update('llm', { contextSize: num(e.target.value) })} />
      </Field>
      <Field label="Temperatur" hint="0 = sachlich, 1 = kreativ">
        <input type="number" step="0.1" value={s.llm.temperature} onChange={(e) => update('llm', { temperature: num(e.target.value) })} />
      </Field>
      <Field label="Maximale Antwortlänge (Tokens)">
        <input type="number" value={s.llm.maxTokens} onChange={(e) => update('llm', { maxTokens: num(e.target.value) })} />
      </Field>
      {s.llm.provider === 'ollama' && (
        <Field label="Im Speicher halten (keep_alive)" hint="-1 = dauerhaft im VRAM (schnellste Antworten), z. B. 30m">
          <input value={s.llm.keepAlive} onChange={(e) => update('llm', { keepAlive: e.target.value })} />
        </Field>
      )}
      <Field label="Erinnerungen im Prompt" hint="So viele passende Erinnerungen bekommt das Modell mit">
        <input type="number" value={s.memory.topK} onChange={(e) => update('memory', { topK: num(e.target.value) })} />
      </Field>
      <Check label="Gespräche am Ende zusammenfassen und merken" checked={s.memory.summarize} onChange={(v) => update('memory', { summarize: v })} />
    </div>
  )
}
function SpeechTab({ s, update }: { s: Settings; update: Update }) {
  return (
    <div className="form-grid">
      <Field label="Whisper-Modell" hint="z. B. ggml-large-v3-turbo.bin, ggml-large-v3-turbo-q8_0.bin, ggml-base.bin – wird beim Neustart geladen">
        <input value={s.speech.sttModelFile} onChange={(e) => update('speech', { sttModelFile: e.target.value })} />
      </Field>
      <Field label="Sprache" hint="de, en, … oder auto">
        <input value={s.speech.language} onChange={(e) => update('speech', { language: e.target.value })} />
      </Field>
      <Field label="Sprachausgabe">
        <select value={s.speech.ttsEngine} onChange={(e) => update('speech', { ttsEngine: e.target.value as Settings['speech']['ttsEngine'] })}>
          <option value="piper">Piper (lokal, Deutsch)</option>
          <option value="kokoro">Kokoro (OpenAI-kompatibler Server)</option>
        </select>
      </Field>
      <Field label="Piper-Stimme" hint="z. B. de_DE-thorsten-high, de_DE-thorsten-medium, de_DE-kerstin-low – wird beim Neustart geladen">
        <input value={s.speech.piperVoice} onChange={(e) => update('speech', { piperVoice: e.target.value })} />
      </Field>
      <Field label="Sprechtempo" hint="1.0 = normal, kleiner = schneller">
        <input type="number" step="0.05" value={s.speech.lengthScale} onChange={(e) => update('speech', { lengthScale: num(e.target.value) })} />
      </Field>
      {s.speech.ttsEngine === 'kokoro' && (
        <>
          <Field label="Kokoro-Adresse">
            <input value={s.speech.kokoroBaseUrl} onChange={(e) => update('speech', { kokoroBaseUrl: e.target.value })} />
          </Field>
          <Field label="Kokoro-Stimme">
            <input value={s.speech.kokoroVoice} onChange={(e) => update('speech', { kokoroVoice: e.target.value })} />
          </Field>
        </>
      )}
    </div>
  )
}

function AssistantTab({ s, update }: { s: Settings; update: Update }) {
  return (
    <div className="form-grid">
      <Field label="Name des Assistenten">
        <input value={s.assistant.name} onChange={(e) => update('assistant', { name: e.target.value })} />
      </Field>
      <Field label="Systemprompt" hint="{name} = Name des Assistenten, {datetime} = aktuelles Datum und Uhrzeit">
        <textarea rows={9} value={s.assistant.systemPrompt} onChange={(e) => update('assistant', { systemPrompt: e.target.value })} />
      </Field>
      <Field label="Gesprächsende nach Stille (Sekunden)" hint="Danach wird der Verlauf verworfen">
        <input
          type="number"
          value={s.assistant.idleTimeoutSeconds}
          onChange={(e) => update('assistant', { idleTimeoutSeconds: num(e.target.value) })}
        />
      </Field>
      <Check label="Gäste beim Ankommen begrüßen" checked={s.face.greetGuests} onChange={(v) => update('face', { greetGuests: v })} />
      <Field label="Begrüßung für Gäste">
        <input value={s.face.guestGreeting} onChange={(e) => update('face', { guestGreeting: e.target.value })} />
      </Field>
    </div>
  )
}

function FaceTab({ s, update }: { s: Settings; update: Update }) {
  return (
    <div className="form-grid">
      <Check label="Gesichtserkennung aktiv" checked={s.face.enabled} onChange={(v) => update('face', { enabled: v })} />
      <Field label="Erkennungsschwelle" hint="Ab dieser Ähnlichkeit gilt ein Gesicht als bekannt. Höher = strenger (Standard 0,40)">
        <input type="number" step="0.01" value={s.face.matchThreshold} onChange={(e) => update('face', { matchThreshold: num(e.target.value) })} />
      </Field>
      <Field label="Mindestgröße eines Gesichts (Pixel)" hint="Kleinere Gesichter (Leute weiter hinten im Raum) werden ignoriert">
        <input type="number" value={s.face.minFaceSize} onChange={(e) => update('face', { minFaceSize: num(e.target.value) })} />
      </Field>
      <Field label="Person gilt als gegangen nach (Sekunden)" hint="Dann endet das Gespräch">
        <input
          type="number"
          value={s.face.leaveTimeoutSeconds}
          onChange={(e) => update('face', { leaveTimeoutSeconds: num(e.target.value) })}
        />
      </Field>
    </div>
  )
}

function SystemTab({ api }: { api: AdminApi }) {
  const [kiosk, setKiosk] = useState<boolean | null>(null)
  const [pin, setPin] = useState('')
  const [message, setMessage] = useState<string | null>(null)
  const bridge = window.officeCompanion

  useEffect(() => {
    void bridge?.app.getKiosk().then(setKiosk)
  }, [bridge])

  const changePin = async () => {
    try {
      await api.changePin(pin)
      setPin('')
      setMessage('PIN geändert.')
    } catch (e) {
      setMessage((e as Error).message)
    }
  }

  return (
    <div className="form-grid">
      {kiosk !== null && (
        <Check
          label="Kiosk-Modus: Vollbild und immer im Vordergrund"
          checked={kiosk}
          onChange={(v) => void bridge?.app.setKiosk(v).then(setKiosk)}
        />
      )}
      <Field label="Neue Admin-PIN" hint="4–12 Ziffern">
        <div className="inline">
          <input type="password" inputMode="numeric" value={pin} onChange={(e) => setPin(e.target.value.replace(/\D/g, ''))} />
          <button className="chip-button" disabled={pin.length < 4} onClick={() => void changePin()}>
            Ändern
          </button>
        </div>
      </Field>
      {message && <p className="form-ok">{message}</p>}
      <div className="system-actions">
        <button className="neon-button" onClick={() => void bridge?.app.restart()}>
          Neu starten
        </button>
        <button className="neon-button danger" onClick={() => void bridge?.app.quit()}>
          App beenden
        </button>
      </div>
      <p className="dim">
        Datenschutz: Alles läuft lokal. Gespeichert werden nur Personen, die beim Kennenlernen eingewilligt haben – verschlüsselt
        auf diesem Rechner. Bilder und Audio werden nie gespeichert.
      </p>
    </div>
  )
}
