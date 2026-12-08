import { useEffect, useMemo, useRef, useState, type FormEvent, type ReactNode } from 'react'
import { AdminApi, type Settings, type TestResult, type WeatherTestResult } from './api'
import { MemoryAdmin } from './MemoryAdmin'

type Tab = 'llm' | 'speech' | 'assistant' | 'face' | 'weather' | 'memory' | 'system'

const TABS: { id: Tab; label: string }[] = [
  { id: 'llm', label: 'Language model' },
  { id: 'speech', label: 'Speech' },
  { id: 'assistant', label: 'Assistant' },
  { id: 'face', label: 'Face recognition' },
  { id: 'weather', label: 'Weather' },
  { id: 'memory', label: 'Memory' },
  { id: 'system', label: 'System' }
]

type Option = { value: string; label: string }

/** The app works in English only – speech recognition is English or auto-detect. */
const STT_LANGUAGES: Option[] = [
  { value: 'en', label: 'English' },
  { value: 'auto', label: 'Auto-detect accent (answers stay English)' }
]

const WHISPER_MODELS: Option[] = [
  { value: 'ggml-large-v3-turbo.bin', label: 'large-v3-turbo – best quality (1.6 GB, recommended with GPU)' },
  { value: 'ggml-large-v3-turbo-q8_0.bin', label: 'large-v3-turbo q8 – nearly as good, smaller (0.9 GB)' },
  { value: 'ggml-large-v3-turbo-q5_0.bin', label: 'large-v3-turbo q5 – smaller (0.6 GB)' },
  { value: 'ggml-medium.en.bin', label: 'medium.en – English only (1.5 GB)' },
  { value: 'ggml-small.en.bin', label: 'small.en – English only, fast on CPU (0.5 GB)' },
  { value: 'ggml-base.en.bin', label: 'base.en – English only, very fast (0.15 GB)' },
  { value: 'ggml-tiny.en.bin', label: 'tiny.en – English only, fastest, lowest quality (0.08 GB)' }
]

const PIPER_VOICES: Option[] = [
  { value: 'en_US-lessac-high', label: 'Lessac (US, female) – high quality' },
  { value: 'en_US-lessac-medium', label: 'Lessac (US, female) – medium, faster' },
  { value: 'en_US-ryan-high', label: 'Ryan (US, male) – high quality' },
  { value: 'en_US-amy-medium', label: 'Amy (US, female)' },
  { value: 'en_US-libritts_r-medium', label: 'LibriTTS-R (US, varied)' },
  { value: 'en_GB-alan-medium', label: 'Alan (GB, male)' },
  { value: 'en_GB-jenny_dioco-medium', label: 'Jenny (GB, female)' },
  { value: 'en_GB-northern_english_male-medium', label: 'Northern English (GB, male)' }
]

const KOKORO_VOICES: Option[] = [
  { value: 'af_heart', label: 'Heart (US, female)' },
  { value: 'af_bella', label: 'Bella (US, female)' },
  { value: 'af_nicole', label: 'Nicole (US, female)' },
  { value: 'am_adam', label: 'Adam (US, male)' },
  { value: 'am_michael', label: 'Michael (US, male)' },
  { value: 'bf_emma', label: 'Emma (GB, female)' },
  { value: 'bm_george', label: 'George (GB, male)' }
]

/** Settings and memory management – admin PIN required. */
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
          <h2>Settings</h2>
          <button className="chip-button" onClick={close}>
            Close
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
          setError('The PINs do not match.')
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

  if (pinSet === null) return <p className="dim">{error ?? 'Loading …'}</p>
  return (
    <form className="pin-gate" onSubmit={submit}>
      <p className="pin-title">{pinSet ? 'Enter admin PIN' : 'Set admin PIN'}</p>
      {!pinSet && <p className="dim">The PIN protects the settings and everyone's memory. 4–12 digits.</p>}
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
          placeholder="Repeat PIN"
          className="pin-input"
        />
      )}
      {error && <p className="form-error">{error}</p>}
      <button className="neon-button" type="submit" disabled={pin.length < 4}>
        {pinSet ? 'Sign in' : 'Set PIN'}
      </button>
    </form>
  )
}

// ---- Tabs --------------------------------------------------------------------------------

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
        {!settings && !error && <p className="dim">Loading …</p>}
        {settings && tab === 'llm' && <LlmTab api={api} s={settings} update={update} />}
        {settings && tab === 'speech' && <SpeechTab s={settings} update={update} />}
        {settings && tab === 'assistant' && <AssistantTab s={settings} update={update} />}
        {settings && tab === 'face' && <FaceTab s={settings} update={update} />}
        {settings && tab === 'weather' && <WeatherTab api={api} s={settings} update={update} />}
        {tab === 'memory' && <MemoryAdmin api={api} />}
        {tab === 'system' && <SystemTab api={api} />}

        {tab !== 'memory' && tab !== 'system' && settings && (
          <footer className="settings-foot">
            {error && <p className="form-error">{error}</p>}
            {saved && !dirty && (
              <div className="restart-hint">
                Saved. Changes take effect after a restart (new models or voices are downloaded then).
                <button className="neon-button" onClick={() => void window.officeCompanion?.app.restart()}>
                  Restart now
                </button>
              </div>
            )}
            <button className="neon-button" disabled={!dirty} onClick={() => void save()}>
              Save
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

/** Dropdown; a current value that is not in the list stays selectable (marked as custom). */
function Select({ value, options, onChange }: { value: string; options: Option[]; onChange: (v: string) => void }) {
  return (
    <select value={value} onChange={(e) => onChange(e.target.value)}>
      {!options.some((o) => o.value === value) && <option value={value}>{value} (custom)</option>}
      {options.map((o) => (
        <option key={o.value} value={o.value}>
          {o.label}
        </option>
      ))}
    </select>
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
  // Load installed models automatically (and again when provider or address change)
  useEffect(() => {
    const t = window.setTimeout(() => void runTest(), 500)
    return () => window.clearTimeout(t)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [s.llm.provider, s.llm.baseUrl])

  const models = test?.models ?? []
  const modelPicker = (value: string, onChange: (v: string) => void, placeholder: string) =>
    models.length > 0 && !manual ? (
      <select value={value} onChange={(e) => onChange(e.target.value)}>
        {!models.includes(value) && <option value={value}>{value} – not installed!</option>}
        {models.map((m) => (
          <option key={m} value={m}>
            {m}
          </option>
        ))}
      </select>
    ) : (
      <input value={value} onChange={(e) => onChange(e.target.value)} placeholder={placeholder} />
    )

  return (
    <div className="form-grid">
      <Field label="Provider" hint="Ollama (recommended) or an OpenAI-compatible server such as llama.cpp or LM Studio">
        <select value={s.llm.provider} onChange={(e) => update('llm', { provider: e.target.value as Settings['llm']['provider'] })}>
          <option value="ollama">Ollama</option>
          <option value="openai">OpenAI-compatible</option>
        </select>
      </Field>
      <Field
        label="Address"
        hint="This computer (http://127.0.0.1:11434) or a computer in the local network, e.g. http://192.168.1.50:11434 or http://gpu-pc:11434. Internet addresses are blocked (privacy)."
      >
        <div className="inline">
          <input value={s.llm.baseUrl} onChange={(e) => update('llm', { baseUrl: e.target.value })} />
          <button className="chip-button" onClick={() => void runTest()} disabled={testing}>
            {testing ? 'Testing …' : 'Test connection'}
          </button>
        </div>
      </Field>
      {test && <p className={test.ok ? 'form-ok' : 'form-error'}>{test.message}</p>}
      <Field
        label="Model"
        hint="Choose from the installed models. You install new models yourself in Ollama (e.g. ollama pull …) – the app never downloads models."
      >
        {modelPicker(s.llm.model, (v) => update('llm', { model: v }), 'e.g. qwen3.6:35b-a3b')}
      </Field>
      <Field label="Embedding model (memory)" hint="Used to search memories, e.g. bge-m3">
        {modelPicker(s.memory.embeddingModel, (v) => update('memory', { embeddingModel: v }), 'e.g. bge-m3')}
      </Field>
      {models.length > 0 && (
        <button className="chip-button align-start" onClick={() => setManual((m) => !m)}>
          {manual ? 'Choose from list' : 'Enter model name manually'}
        </button>
      )}
      {s.llm.provider === 'openai' && (
        <Field label="API key (optional)">
          <input type="password" value={s.llm.apiKey} onChange={(e) => update('llm', { apiKey: e.target.value })} />
        </Field>
      )}
      <Field label="Context size (tokens)">
        <input type="number" value={s.llm.contextSize} onChange={(e) => update('llm', { contextSize: num(e.target.value) })} />
      </Field>
      <Field label="Temperature" hint="0 = factual, 1 = creative">
        <input type="number" step="0.1" value={s.llm.temperature} onChange={(e) => update('llm', { temperature: num(e.target.value) })} />
      </Field>
      <Field label="Maximum answer length (tokens)">
        <input type="number" value={s.llm.maxTokens} onChange={(e) => update('llm', { maxTokens: num(e.target.value) })} />
      </Field>
      {s.llm.provider === 'ollama' && (
        <Field label="Keep in memory (keep_alive)" hint="-1 = keep in VRAM permanently (fastest answers), e.g. 30m">
          <input value={s.llm.keepAlive} onChange={(e) => update('llm', { keepAlive: e.target.value })} />
        </Field>
      )}
      <Field label="Memories in the prompt" hint="How many matching memories the model receives">
        <input type="number" value={s.memory.topK} onChange={(e) => update('memory', { topK: num(e.target.value) })} />
      </Field>
      <Check label="Summarize conversations at the end and remember them" checked={s.memory.summarize} onChange={(v) => update('memory', { summarize: v })} />
    </div>
  )
}

function SpeechTab({ s, update }: { s: Settings; update: Update }) {
  return (
    <div className="form-grid">
      <Field label="Speech recognition language" hint="The assistant always speaks English">
        <Select value={s.speech.language} options={STT_LANGUAGES} onChange={(v) => update('speech', { language: v })} />
      </Field>
      <Field label="Whisper model" hint="Downloaded on restart if missing">
        <Select value={s.speech.sttModelFile} options={WHISPER_MODELS} onChange={(v) => update('speech', { sttModelFile: v })} />
      </Field>
      <Field label="Speech output">
        <select value={s.speech.ttsEngine} onChange={(e) => update('speech', { ttsEngine: e.target.value as Settings['speech']['ttsEngine'] })}>
          <option value="piper">Piper (local)</option>
          <option value="kokoro">Kokoro (OpenAI-compatible server)</option>
        </select>
      </Field>
      {s.speech.ttsEngine === 'piper' && (
        <Field label="Piper voice" hint="Downloaded on restart if missing">
          <Select value={s.speech.piperVoice} options={PIPER_VOICES} onChange={(v) => update('speech', { piperVoice: v })} />
        </Field>
      )}
      <Field label="Speaking rate" hint="1.0 = normal, smaller = faster">
        <input type="number" step="0.05" value={s.speech.lengthScale} onChange={(e) => update('speech', { lengthScale: num(e.target.value) })} />
      </Field>
      {s.speech.ttsEngine === 'kokoro' && (
        <>
          <Field label="Kokoro address">
            <input value={s.speech.kokoroBaseUrl} onChange={(e) => update('speech', { kokoroBaseUrl: e.target.value })} />
          </Field>
          <Field label="Kokoro voice">
            <Select value={s.speech.kokoroVoice} options={KOKORO_VOICES} onChange={(v) => update('speech', { kokoroVoice: v })} />
          </Field>
        </>
      )}
    </div>
  )
}

function AssistantTab({ s, update }: { s: Settings; update: Update }) {
  return (
    <div className="form-grid">
      <Field label="Assistant name">
        <input value={s.assistant.name} onChange={(e) => update('assistant', { name: e.target.value })} />
      </Field>
      <Field label="System prompt" hint="{name} = assistant name, {datetime} = current date and time">
        <textarea rows={9} value={s.assistant.systemPrompt} onChange={(e) => update('assistant', { systemPrompt: e.target.value })} />
      </Field>
      <Field label="End conversation after silence (seconds)" hint="The history is discarded afterwards">
        <input
          type="number"
          value={s.assistant.idleTimeoutSeconds}
          onChange={(e) => update('assistant', { idleTimeoutSeconds: num(e.target.value) })}
        />
      </Field>
      <Check label="Greet guests when they arrive" checked={s.face.greetGuests} onChange={(v) => update('face', { greetGuests: v })} />
      <Field label="Greeting for guests">
        <input value={s.face.guestGreeting} onChange={(e) => update('face', { guestGreeting: e.target.value })} />
      </Field>
    </div>
  )
}

function FaceTab({ s, update }: { s: Settings; update: Update }) {
  return (
    <div className="form-grid">
      <Check label="Face recognition enabled" checked={s.face.enabled} onChange={(v) => update('face', { enabled: v })} />
      <Field label="Recognition threshold" hint="Similarity from which a face counts as known. Higher = stricter (default 0.40)">
        <input type="number" step="0.01" value={s.face.matchThreshold} onChange={(e) => update('face', { matchThreshold: num(e.target.value) })} />
      </Field>
      <Field label="Minimum face size (pixels)" hint="Smaller faces (people further back in the room) are ignored">
        <input type="number" value={s.face.minFaceSize} onChange={(e) => update('face', { minFaceSize: num(e.target.value) })} />
      </Field>
      <Field label="Person counts as gone after (seconds)" hint="The conversation ends then">
        <input
          type="number"
          value={s.face.leaveTimeoutSeconds}
          onChange={(e) => update('face', { leaveTimeoutSeconds: num(e.target.value) })}
        />
      </Field>
    </div>
  )
}

function WeatherTab({ api, s, update }: { api: AdminApi; s: Settings; update: Update }) {
  const [test, setTest] = useState<WeatherTestResult | null>(null)
  const [testing, setTesting] = useState(false)
  const runTest = async () => {
    setTesting(true)
    try {
      setTest(await api.testWeather(s.weather.location))
    } catch (e) {
      setTest({ ok: false, place: null, report: (e as Error).message })
    } finally {
      setTesting(false)
    }
  }
  return (
    <div className="form-grid">
      <Check
        label="Weather tool enabled (the assistant can look up the weather)"
        checked={s.weather.enabled}
        onChange={(v) => update('weather', { enabled: v })}
      />
      <Field
        label="Default location"
        hint="Used when nobody names a place, e.g. 'Hamburg, Germany'. Only the place name is sent to Open-Meteo – never anything about a person."
      >
        <div className="inline">
          <input
            value={s.weather.location}
            maxLength={80}
            placeholder="e.g. Hamburg, Germany"
            onChange={(e) => {
              update('weather', { location: e.target.value })
              setTest(null)
            }}
          />
          <button className="chip-button" onClick={() => void runTest()} disabled={testing || !s.weather.location.trim()}>
            {testing ? 'Checking …' : 'Check location'}
          </button>
        </div>
      </Field>
      {test && (
        <div className={test.ok ? 'form-ok' : 'form-error'}>
          {test.ok ? <strong>Found: {test.place}</strong> : test.report}
          {test.ok && <pre className="weather-report">{test.report}</pre>}
        </div>
      )}
    </div>
  )
}

function SystemTab({ api }: { api: AdminApi }) {
  const [kiosk, setKiosk] = useState<boolean | null>(null)
  const [keepAwake, setKeepAwake] = useState<boolean | null>(null)
  const [pin, setPin] = useState('')
  const [message, setMessage] = useState<string | null>(null)
  const bridge = window.officeCompanion

  useEffect(() => {
    void bridge?.app.getKiosk().then(setKiosk)
    void bridge?.app.getKeepAwake().then(setKeepAwake)
  }, [bridge])

  const changePin = async () => {
    try {
      await api.changePin(pin)
      setPin('')
      setMessage('PIN changed.')
    } catch (e) {
      setMessage((e as Error).message)
    }
  }

  return (
    <div className="form-grid">
      {kiosk !== null && (
        <Check
          label="Kiosk mode: full screen and always on top"
          checked={kiosk}
          onChange={(v) => void bridge?.app.setKiosk(v).then(setKiosk)}
        />
      )}
      {keepAwake !== null && (
        <Check
          label="Keep this computer awake: no display sleep, standby or screen lock while the app runs"
          checked={keepAwake}
          onChange={(v) => void bridge?.app.setKeepAwake(v).then(setKeepAwake)}
        />
      )}
      <Field label="New admin PIN" hint="4–12 digits">
        <div className="inline">
          <input type="password" inputMode="numeric" value={pin} onChange={(e) => setPin(e.target.value.replace(/\D/g, ''))} />
          <button className="chip-button" disabled={pin.length < 4} onClick={() => void changePin()}>
            Change
          </button>
        </div>
      </Field>
      {message && <p className="form-ok">{message}</p>}
      <div className="system-actions">
        <button className="neon-button" onClick={() => void bridge?.app.restart()}>
          Restart
        </button>
        <button className="neon-button danger" onClick={() => void bridge?.app.quit()}>
          Quit app
        </button>
      </div>
      <p className="dim">
        Privacy: everything runs locally. Only people who agreed while getting to know the assistant are stored – encrypted on
        this computer. Images and audio are never stored.
      </p>
    </div>
  )
}
