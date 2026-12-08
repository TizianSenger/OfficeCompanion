import { readFile, writeFile } from 'node:fs/promises'
import { extname, join, normalize, sep } from 'node:path'
import { app, BrowserWindow, ipcMain, protocol, session } from 'electron'
import { BackendProcess, isBackendUp } from './backend'
import { resolvePaths } from './paths'
import { runSetup } from './setup'

const DEV_URL = process.env['ELECTRON_RENDERER_URL']
const APP_ORIGIN = 'app://officecompanion'

// ---- Boot-Status für die Startanzeige im Fenster --------------------------------------
type BootPhase = 'setup' | 'backend' | 'ready' | 'error'
interface BootStatus {
  phase: BootPhase
  message: string
  log: string[]
}
const boot: BootStatus = { phase: 'backend', message: 'Starte …', log: [] }
let mainWindow: BrowserWindow | null = null
let backend: BackendProcess | null = null

function setBoot(phase: BootPhase, message: string): void {
  boot.phase = phase
  boot.message = message
  mainWindow?.webContents.send('boot:status', boot)
}

function bootLog(line: string): void {
  boot.log.push(line)
  if (boot.log.length > 200) boot.log.shift()
  mainWindow?.webContents.send('boot:status', boot)
}

// ---- Eigenes Protokoll app:// für den gebauten Renderer --------------------------------
// Nötig, weil fetch() auf file:// nicht geht (VAD-Modell, WASM) und als sicherer Ursprung
// für Mikrofon und WebSocket-Origin-Prüfung.
protocol.registerSchemesAsPrivileged([
  { scheme: 'app', privileges: { standard: true, secure: true, supportFetchAPI: true, stream: true } }
])

const MIME: Record<string, string> = {
  '.html': 'text/html',
  '.js': 'text/javascript',
  '.mjs': 'text/javascript',
  '.css': 'text/css',
  '.wasm': 'application/wasm',
  '.onnx': 'application/octet-stream',
  '.json': 'application/json',
  '.svg': 'image/svg+xml',
  '.png': 'image/png'
}

function registerAppProtocol(): void {
  const root = normalize(join(__dirname, '..', 'renderer'))
  protocol.handle('app', async (request) => {
    const url = new URL(request.url)
    const relative = decodeURIComponent(url.pathname === '/' ? '/index.html' : url.pathname)
    const file = normalize(join(root, relative))
    if (!file.startsWith(root + sep)) return new Response('Forbidden', { status: 403 })
    try {
      const body = await readFile(file)
      return new Response(body, { headers: { 'Content-Type': MIME[extname(file)] ?? 'application/octet-stream' } })
    } catch {
      return new Response('Not found', { status: 404 })
    }
  })
}

// ---- Sicherheit: nur lokale Verbindungen, nur Kamera/Mikrofon für die eigene App ------
const LOCAL_HOSTS = new Set(['127.0.0.1', 'localhost', '[::1]'])
const LOCAL_SCHEMES = new Set(['app:', 'devtools:', 'chrome-extension:', 'data:', 'blob:'])

function isLocalUrl(raw: string): boolean {
  try {
    const url = new URL(raw)
    return LOCAL_SCHEMES.has(url.protocol) || LOCAL_HOSTS.has(url.hostname)
  } catch {
    return false
  }
}

function isAppOrigin(raw: string): boolean {
  try {
    const url = new URL(raw)
    // Achtung: Für eigene Schemes ist URL.origin laut Standard "null" – daher Protokoll + Host vergleichen.
    if (url.protocol === 'app:' && url.host === 'officecompanion') return true
    return DEV_URL !== undefined && url.origin === new URL(DEV_URL).origin
  } catch {
    return false
  }
}

function hardenSession(): void {
  const ses = session.defaultSession
  // Datenschutz: Jede Anfrage, die nicht an localhost oder die App geht, wird blockiert.
  ses.webRequest.onBeforeRequest((details, callback) => {
    const blocked = !isLocalUrl(details.url)
    if (blocked) console.warn(`[netz] blockiert: ${details.url}`)
    callback({ cancel: blocked })
  })
  ses.setPermissionRequestHandler((wc, permission, callback) => {
    callback(permission === 'media' && isAppOrigin(wc.getURL()))
  })
  ses.setPermissionCheckHandler((_wc, permission, requestingOrigin) => {
    return permission === 'media' && isAppOrigin(requestingOrigin)
  })
}

// ---- Fenster -----------------------------------------------------------------------------
function createWindow(): void {
  mainWindow = new BrowserWindow({
    width: 1400,
    height: 900,
    minWidth: 1024,
    minHeight: 700,
    title: 'OfficeCompanion',
    backgroundColor: '#101418',
    autoHideMenuBar: true,
    show: false,
    webPreferences: {
      preload: join(__dirname, '../preload/index.js'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true,
      webSecurity: true
    }
  })
  mainWindow.once('ready-to-show', () => mainWindow?.show())
  mainWindow.webContents.on('will-navigate', (event, url) => {
    if (!isAppOrigin(url)) event.preventDefault()
  })
  mainWindow.webContents.setWindowOpenHandler(() => ({ action: 'deny' }))
  mainWindow.on('closed', () => (mainWindow = null))

  if (DEV_URL) void mainWindow.loadURL(DEV_URL)
  else void mainWindow.loadURL(`${APP_ORIGIN}/index.html`)

  // Nur für Entwicklung/Tests: Bildschirmfotos nur vom App-Fenster, z. B. OC_SCREENSHOT=C:\tmp\shot (→ shot-1.png …)
  const shot = process.env['OC_SCREENSHOT']
  if (shot && !app.isPackaged) {
    const delays = (process.env['OC_SCREENSHOT_AT'] ?? '20000').split(',').map(Number)
    delays.forEach((ms, i) =>
      setTimeout(() => {
        void mainWindow?.webContents.capturePage().then((img) => writeFile(`${shot}-${i + 1}.png`, img.toPNG()))
      }, ms)
    )
  }
}

// ---- Startablauf: Einrichtung → Backend → bereit ----------------------------------------
async function bootSequence(): Promise<void> {
  const paths = resolvePaths()
  try {
    if (paths.setupScript) {
      setBoot('setup', 'Einrichtung: prüfe Werkzeuge und Modelle …')
      await runSetup(paths.setupScript, paths.home, bootLog)
    }
    if (await isBackendUp()) {
      setBoot('ready', 'Backend läuft bereits')
      return
    }
    if (!paths.backendJar) {
      // npm run dev ohne Jar: Backend wird separat gestartet (mvnw spring-boot:run).
      setBoot('ready', 'Entwicklungsmodus – Backend separat starten')
      return
    }
    setBoot('backend', 'Starte Backend …')
    backend = new BackendProcess(paths.java, paths.backendJar, paths.home)
    await backend.start(bootLog)
    setBoot('ready', 'Bereit')
  } catch (e) {
    setBoot('error', e instanceof Error ? e.message : String(e))
  }
}

ipcMain.handle('boot:get', () => boot)
ipcMain.handle('boot:retry', () => {
  if (boot.phase === 'error') void bootSequence()
})

app.whenReady().then(() => {
  registerAppProtocol()
  hardenSession()
  createWindow()
  void bootSequence()
})

app.on('window-all-closed', () => app.quit())

let quitting = false
app.on('before-quit', (event) => {
  if (quitting || !backend) return
  event.preventDefault()
  quitting = true
  void backend.stop().finally(() => app.quit())
})

app.on('web-contents-created', (_e, contents) => {
  contents.setWindowOpenHandler(() => ({ action: 'deny' }))
})
