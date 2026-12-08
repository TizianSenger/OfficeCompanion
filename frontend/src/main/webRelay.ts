import { session } from 'electron'

/**
 * Internetabfragen für das Backend (Wetter-Werkzeug). Sie laufen über das Netzwerk von Electron/Chromium,
 * weil das – wie ein Browser – den Proxy aus den Windows-Einstellungen samt Windows-Anmeldung
 * (Kerberos/NTLM) nutzt; Java kann das am Firmen-Proxy nicht.
 *
 * Datenschutz: Die App blockiert sonst jede Verbindung nach draußen. Hier sind nur die Adressen von
 * Open-Meteo erlaubt, nur https, nur GET, ohne Cookies, mit begrenzter Antwortgröße. Eine eigene Sitzung
 * sorgt dafür, dass die Sperre für das App-Fenster bestehen bleibt.
 */
const ALLOWED_HOSTS = new Set(['api.open-meteo.com', 'geocoding-api.open-meteo.com'])
const MAX_BYTES = 60_000
const TIMEOUT_MS = 12_000

export interface WebResult {
  status: number
  body: string | null
  error: string | null
}

export function isAllowedUrl(url: string): boolean {
  try {
    const u = new URL(url)
    return u.protocol === 'https:' && ALLOWED_HOSTS.has(u.hostname) && !u.username && !u.password && !u.port
  } catch {
    return false
  }
}

export async function relayFetch(url: string): Promise<WebResult> {
  if (!isAllowedUrl(url)) return { status: 0, body: null, error: 'Address not allowed' }
  const ses = session.fromPartition('officecompanion-web-relay', { cache: false })
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), TIMEOUT_MS)
  try {
    const res = await ses.fetch(url, {
      method: 'GET',
      headers: { Accept: 'application/json' },
      credentials: 'omit',
      redirect: 'error',
      signal: controller.signal
    })
    const text = await res.text()
    if (text.length > MAX_BYTES) return { status: res.status, body: null, error: 'Answer too large' }
    return { status: res.status, body: text, error: null }
  } catch (e) {
    const message = e instanceof Error ? (e.name === 'AbortError' ? 'Timeout' : e.message) : String(e)
    return { status: 0, body: null, error: `Network error: ${message}` }
  } finally {
    clearTimeout(timer)
  }
}
