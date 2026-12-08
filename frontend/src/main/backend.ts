import { spawn, spawnSync, type ChildProcess } from 'node:child_process'
import { randomBytes } from 'node:crypto'
import { createWriteStream, mkdirSync } from 'node:fs'
import { join } from 'node:path'

const BACKEND_URL = 'http://127.0.0.1:8765'

export async function isBackendUp(): Promise<boolean> {
  try {
    const res = await fetch(`${BACKEND_URL}/api/health`, { signal: AbortSignal.timeout(1500) })
    return res.ok
  } catch {
    return false
  }
}

/**
 * Startet das Java-Backend als Kindprozess und beendet es wieder sauber
 * (das Backend stoppt dabei whisper-server und Piper).
 */
export class BackendProcess {
  private child: ChildProcess | null = null
  private readonly token = randomBytes(24).toString('hex')

  constructor(
    private readonly java: string,
    private readonly jar: string,
    private readonly home: string,
    private readonly dbKey: string
  ) {}

  async start(onLine: (line: string) => void, timeoutMs = 90_000): Promise<void> {
    const logDir = join(this.home, 'logs')
    mkdirSync(logDir, { recursive: true })
    // Das Backend-Log enthält nur Zustände und Latenzen – keine Gesprächsinhalte.
    const log = createWriteStream(join(logDir, 'backend.log'), { flags: 'w' })

    this.child = spawn(this.java, ['-Dfile.encoding=UTF-8', '-jar', this.jar], {
      cwd: this.home,
      env: {
        ...process.env,
        OC_HOME: this.home,
        OC_PARENT_PID: String(process.pid),
        OC_CONTROL_TOKEN: this.token,
        OC_DB_KEY: this.dbKey
      },
      windowsHide: true,
      // detached: Sonst steckt libuv das Backend in ein Job Object, das beim Absturz von Electron
      // Java sofort hart beendet – whisper-server und Piper blieben dann verwaist zurück.
      // So bemerkt das Backend das Ende von Electron (OC_PARENT_PID) und fährt sauber herunter.
      detached: true,
      stdio: ['ignore', 'pipe', 'pipe']
    })
    const forward = (chunk: Buffer) => {
      log.write(chunk)
      chunk
        .toString('utf8')
        .split(/\r?\n/)
        .filter((l) => l.trim())
        .forEach(onLine)
    }
    this.child.stdout?.on('data', forward)
    this.child.stderr?.on('data', forward)

    let exited: number | null = null
    this.child.on('exit', (code) => {
      exited = code ?? -1
      log.end()
    })

    const deadline = Date.now() + timeoutMs
    while (Date.now() < deadline) {
      if (exited !== null) throw new Error(`Backend hat sich beendet (Exit-Code ${exited}). Log: ${join(logDir, 'backend.log')}`)
      if (await isBackendUp()) return
      await new Promise((r) => setTimeout(r, 300))
    }
    throw new Error('Backend war nach 90 s nicht erreichbar.')
  }

  /** Bittet das Backend, sich zu beenden; notfalls wird der ganze Prozessbaum beendet. */
  async stop(): Promise<void> {
    const child = this.child
    if (!child || child.exitCode !== null) return
    try {
      await fetch(`${BACKEND_URL}/api/control/shutdown`, {
        method: 'POST',
        headers: { 'X-OC-Control-Token': this.token },
        signal: AbortSignal.timeout(2000)
      })
    } catch {
      /* egal – unten wird notfalls hart beendet */
    }
    const exited = await new Promise<boolean>((resolve) => {
      const timer = setTimeout(() => resolve(false), 12_000)
      child.once('exit', () => {
        clearTimeout(timer)
        resolve(true)
      })
    })
    if (!exited && child.pid) {
      spawnSync('taskkill', ['/PID', String(child.pid), '/T', '/F'], { windowsHide: true })
    }
  }
}
