import { spawn } from 'node:child_process'

/**
 * Führt scripts/setup.ps1 aus (prüft und lädt Werkzeuge und Modelle) und meldet jede Zeile.
 * Die installierte App ruft das bei jedem Start auf; ist alles da, dauert es nur einen Moment.
 */
export function runSetup(script: string, home: string, onLine: (line: string) => void): Promise<void> {
  return new Promise((resolve, reject) => {
    const env = { ...process.env, PSModulePath: '' } // Windows PowerShell mit eigenen Modulen
    const child = spawn(
      'powershell.exe',
      ['-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass', '-File', script, '-HomeDir', home, '-NoBuild'],
      { env, windowsHide: true, stdio: ['ignore', 'pipe', 'pipe'] }
    )
    const forward = (chunk: Buffer) =>
      chunk
        .toString('utf8')
        .split(/[\r\n]+/)
        .map((l) => l.trimEnd())
        .filter(Boolean)
        .forEach(onLine)
    child.stdout.on('data', forward)
    child.stderr.on('data', forward)
    child.on('error', reject)
    child.on('exit', (code) =>
      code === 0 ? resolve() : reject(new Error(`Einrichtung fehlgeschlagen (Exit-Code ${code}) – siehe Meldungen oben.`))
    )
  })
}
