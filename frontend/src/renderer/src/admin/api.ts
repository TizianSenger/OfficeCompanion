/** REST-Zugriff auf den PIN-geschützten Admin-Bereich des lokalen Backends. */

const BASE = (import.meta.env['VITE_BACKEND_HTTP_URL'] as string | undefined) ?? 'http://127.0.0.1:8765'

export interface Settings {
  llm: {
    provider: 'ollama' | 'openai'
    baseUrl: string
    model: string
    apiKey: string
    contextSize: number
    temperature: number
    maxTokens: number
    keepAlive: string
  }
  memory: { embeddingModel: string; topK: number; summarize: boolean }
  speech: {
    sttModelFile: string
    language: string
    ttsEngine: 'piper' | 'kokoro'
    piperVoice: string
    lengthScale: number
    kokoroBaseUrl: string
    kokoroVoice: string
  }
  assistant: { name: string; systemPrompt: string; idleTimeoutSeconds: number }
  face: {
    enabled: boolean
    matchThreshold: number
    minFaceSize: number
    leaveTimeoutSeconds: number
    greetGuests: boolean
    guestGreeting: string
  }
  weather: { enabled: boolean; location: string }
}

export interface PersonSummary {
  id: number
  name: string
  role: string | null
  createdAt: string
  faceVectors: number
  memories: number
  conversations: number
  consentAt: string | null
}

export interface PersonDetail {
  person: { id: number; name: string; role: string | null; createdAt: string }
  consents: { timestamp: string; question: string; answer: string; noticeVersion: string }[]
  faceVectors: number
  memories: { id: number; type: string; text: string; createdAt: string }[]
  conversations: { id: number; start: string; end: string; summary: string | null }[]
}

export interface TestResult {
  ok: boolean
  message: string
  models: string[]
}

export interface WeatherTestResult {
  ok: boolean
  place: string | null
  report: string
}

export class AdminApi {
  constructor(private token: string | null = null) {}

  get loggedIn(): boolean {
    return this.token !== null
  }

  private async call<T>(method: string, path: string, body?: unknown): Promise<T> {
    const headers: Record<string, string> = {}
    if (body !== undefined) headers['Content-Type'] = 'application/json'
    if (this.token) headers['X-OC-Admin'] = this.token
    const res = await fetch(`${BASE}/api/admin${path}`, {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body)
    })
    if (!res.ok) {
      let message = `Error ${res.status}`
      try {
        const err = (await res.json()) as { message?: string }
        if (err.message) message = err.message
      } catch {
        /* kein JSON */
      }
      if (res.status === 401 && path !== '/login') this.token = null
      throw new Error(message)
    }
    const text = await res.text()
    return (text ? JSON.parse(text) : undefined) as T
  }

  status = () => this.call<{ pinSet: boolean }>('GET', '/status')

  async setup(pin: string): Promise<void> {
    this.token = (await this.call<{ token: string }>('POST', '/setup', { pin })).token
  }

  async login(pin: string): Promise<void> {
    this.token = (await this.call<{ token: string }>('POST', '/login', { pin })).token
  }

  async logout(): Promise<void> {
    try {
      await this.call('POST', '/logout')
    } finally {
      this.token = null
    }
  }

  changePin = (pin: string) => this.call<void>('PUT', '/pin', { pin })
  settings = () => this.call<Settings>('GET', '/settings')
  saveSettings = (s: Settings) => this.call<{ restartRequired: boolean }>('PUT', '/settings', s)
  testWeather = (location: string) => this.call<WeatherTestResult>('POST', '/settings/test-weather', { location })

  testLlm = (provider: string, baseUrl: string, apiKey: string) =>
    this.call<TestResult>('POST', '/settings/test-llm', { provider, baseUrl, apiKey })
  persons = () => this.call<PersonSummary[]>('GET', '/persons')
  person = (id: number) => this.call<PersonDetail>('GET', `/persons/${id}`)
  updatePerson = (id: number, name: string, role: string) => this.call<void>('PATCH', `/persons/${id}`, { name, role })
  deletePerson = (id: number) => this.call<void>('DELETE', `/persons/${id}`)
  addMemory = (id: number, type: string, text: string) => this.call<{ id: number }>('POST', `/persons/${id}/memories`, { type, text })
  deleteMemory = (id: number) => this.call<void>('DELETE', `/memories/${id}`)
}
