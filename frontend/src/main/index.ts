import { existsSync, mkdirSync, readFileSync } from 'node:fs'
import { readFile, writeFile } from 'node:fs/promises'
import { extname, join, normalize, sep } from 'node:path'
import { app, BrowserWindow, ipcMain, powerSaveBlocker, protocol, session } from 'electron'
import { BackendProcess, isBackendUp } from './backend'
import { resolvePaths } from './paths'
import { databaseKey } from './secrets'
import { runSetup } from './setup'
import { migrateConfigToEnglish } from './configMigration'
import { relayFetch } from './webRelay'

const DEV_URL = process.env['ELECTRON_RENDERER_URL']
const APP_ORIGIN = 'app://officecompanion'
const paths = resolvePaths()
/** Demo-Modus (start.bat -Demo oder OfficeCompanion.exe --demo): simulierte Besucherin statt Kamera und Mikrofon. */
const DEMO = process.env['OC_DEMO'] === '1' || process.argv.includes('--demo')
if (DEMO) process.env['OC_DEMO'] = '1' // gilt auch für das Backend (erbt die Umgebung)

// ---- Boot-Status für die Startanzeige im Fenster --------------------------------------
type BootPhase = 'setup' | 'backend' | 'ready' | 'error'
interface BootStatus {
  phase: BootPhase
  message: string
  log: string[]
}
const boot: BootStatus = { phase: 'backend', message: 'Starting …', log: [] }
let mainWindow: BrowserWindow | null = null
let backend: BackendProcess | null = null
let booting = false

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

// ---- Kiosk: Vollbild und immer im Vordergrund ------------------------------------------
// Einstellung in <home>/ui.json; OC_WINDOWED=1 schaltet es für die Entwicklung ab.
const uiFile = join(paths.home, 'ui.json')

function loadKiosk(): boolean {
  if (process.env['OC_WINDOWED'] === '1') return false
  try {
    return JSON.parse(readFileSync(uiFile, 'utf8')).kiosk !== false
  } catch {
    return true
  }
}

let kiosk = loadKiosk()
let allowClose = false

// ---- Wach halten: Bildschirm aus, Ruhezustand und die daran hängende Sperre verhindern --------
// Wie bei Videoplayern/Präsentationen (Windows-Power-Request "Display required"). Eine per
// Gruppenrichtlinie erzwungene Inaktivitätssperre der IT wird dadurch NICHT umgangen.
function loadUi(): { kiosk?: boolean; keepAwake?: boolean } {
  try {
    return JSON.parse(readFileSync(uiFile, 'utf8'))
  } catch {
    return {}
  }
}

let keepAwake = loadUi().keepAwake !== false
let awakeBlocker: number | null = null

function applyKeepAwake(): void {
  if (keepAwake && awakeBlocker === null) {
    awakeBlocker = powerSaveBlocker.start('prevent-display-sleep')
  } else if (!keepAwake && awakeBlocker !== null) {
    powerSaveBlocker.stop(awakeBlocker)
    awakeBlocker = null
  }
}

async function saveUi(): Promise<void> {
  mkdirSync(paths.home, { recursive: true })
  await writeFile(uiFile, JSON.stringify({ kiosk, keepAwake }, null, 2))
}

function applyKiosk(): void {
  if (!mainWindow) return
  mainWindow.setAlwaysOnTop(kiosk, 'screen-saver')
  mainWindow.setFullScreen(kiosk)
  mainWindow.setKiosk(kiosk)
  mainWindow.setMenuBarVisibility(false)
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
    backgroundColor: '#03040b',
    autoHideMenuBar: true,
    fullscreen: kiosk,
    kiosk,
    alwaysOnTop: kiosk,
    show: false,
    webPreferences: {
      preload: join(__dirname, '../preload/index.js'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true,
      webSecurity: true
    }
  })
  mainWindow.once('ready-to-show', () => {
    applyKiosk()
    mainWindow?.show()
  })
  // Im Kiosk-Modus lässt sich das Fenster nicht einfach schließen (Alt+F4) – nur über Einstellungen → System.
  mainWindow.on('close', (event) => {
    if (kiosk && !allowClose) event.preventDefault()
  })
  // Falls ein anderes Fenster sich davorschiebt: wieder nach vorn
  mainWindow.on('blur', () => {
    if (kiosk) setTimeout(() => mainWindow?.moveTop(), 300)
  })
  mainWindow.webContents.on('will-navigate', (event, url) => {
    if (!isAppOrigin(url)) event.preventDefault()
  })
  mainWindow.webContents.setWindowOpenHandler(() => ({ action: 'deny' }))
  mainWindow.on('closed', () => (mainWindow = null))

  const query = DEMO ? '?demo=1' : ''
  if (DEV_URL) void mainWindow.loadURL(DEV_URL + query)
  else void mainWindow.loadURL(`${APP_ORIGIN}/index.html${query}`)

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
  if (booting) return
  booting = true
  try {
    boot.log = []
    if (backend) {
      setBoot('backend', 'Restarting …')
      await backend.stop()
      backend = null
    }
    try {
      for (const change of migrateConfigToEnglish(paths.home)) bootLog(`Settings updated: ${change}`)
    } catch (e) {
      bootLog(`Could not update the settings file: ${e instanceof Error ? e.message : String(e)}`)
    }
    if (paths.setupScript) {
      setBoot('setup', 'Setup: checking tools and models …')
      await runSetup(paths.setupScript, paths.home, bootLog)
    }
    if (await isBackendUp()) {
      setBoot('ready', 'Backend already running')
      return
    }
    if (!paths.backendJar) {
      // npm run dev ohne Jar: Backend wird separat gestartet (mvnw spring-boot:run).
      setBoot('ready', 'Development mode – start the backend separately')
      return
    }
    setBoot('backend', 'Starting backend …')
    backend = new BackendProcess(paths.java, paths.backendJar, paths.home, databaseKey(paths.home, DEMO))
    await backend.start(bootLog)
    setBoot('ready', 'Ready')
  } catch (e) {
    setBoot('error', e instanceof Error ? e.message : String(e))
  } finally {
    booting = false
  }
}

ipcMain.handle('boot:get', () => boot)
ipcMain.handle('boot:retry', () => {
  if (boot.phase === 'error') void bootSequence()
})
// Nach geänderten Einstellungen: Einrichtung (lädt z. B. neue Modelle) und Backend neu starten
ipcMain.handle('app:restart', () => {
  void bootSequence()
})
ipcMain.handle('app:getKiosk', () => kiosk)
ipcMain.handle('app:setKiosk', async (_e, value: boolean) => {
  kiosk = Boolean(value)
  await saveUi()
  applyKiosk()
  return kiosk
})
ipcMain.handle('app:getKeepAwake', () => keepAwake)
ipcMain.handle('app:setKeepAwake', async (_e, value: boolean) => {
  keepAwake = Boolean(value)
  await saveUi()
  applyKeepAwake()
  return keepAwake
})
// Internetabfrage für das Wetter-Werkzeug (nur Open-Meteo, siehe webRelay.ts)
ipcMain.handle('web:fetch', (_e, url: unknown) => relayFetch(String(url ?? '')))
ipcMain.handle('app:quit', () => {
  allowClose = true
  app.quit()
})

app.whenReady().then(() => {
  if (!existsSync(paths.home)) mkdirSync(paths.home, { recursive: true })
  registerAppProtocol()
  hardenSession()
  applyKeepAwake()
  createWindow()
  void bootSequence()
})

app.on('window-all-closed', () => app.quit())

let quitting = false
app.on('before-quit', (event) => {
  allowClose = true
  if (quitting || !backend) return
  event.preventDefault()
  quitting = true
  void backend.stop().finally(() => app.quit())
})

app.on('web-contents-created', (_e, contents) => {
  contents.setWindowOpenHandler(() => ({ action: 'deny' }))
})
