import { spawnSync } from 'node:child_process'
import { randomBytes } from 'node:crypto'
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'

/**
 * Schlüssel der verschlüsselten Datenbank, geschützt mit Windows-DPAPI (Bereich "CurrentUser").
 * Er liegt in {@code <home>/data/db.key.enc} (im Demo-Modus unter {@code <home>/data-demo/db.key.enc})
 * und ist nur für dieses Windows-Konto auf diesem Rechner
 * lesbar – unabhängig davon, aus welchem App-Ordner OfficeCompanion gestartet wird.
 *
 * DPAPI wird über Windows PowerShell (.NET ProtectedData) angesprochen; das Geheimnis wird per
 * Umgebungsvariable übergeben, nie über die Kommandozeile.
 */
export function databaseKey(home: string, demo = false): string {
  const dir = join(home, demo ? 'data-demo' : 'data')
  const file = join(dir, 'db.key.enc')
  if (existsSync(file)) {
    const content = readFileSync(file, 'utf8').trim()
    if (!content.startsWith('dpapi:')) {
      throw new Error(`Unknown format of the key file ${file}.`)
    }
    return dpapi('Unprotect', content.substring('dpapi:'.length))
  }
  mkdirSync(dir, { recursive: true })
  const key = randomBytes(32).toString('hex')
  const protectedKey = dpapi('Protect', key)
  writeFileSync(file, `dpapi:${protectedKey}\n`)
  // Gegenprobe: lässt er sich wieder lesen?
  if (dpapi('Unprotect', protectedKey) !== key) throw new Error('DPAPI cross-check failed.')
  return key
}

function dpapi(mode: 'Protect' | 'Unprotect', value: string): string {
  const script =
    mode === 'Protect'
      ? "Add-Type -AssemblyName System.Security; $b = [Text.Encoding]::UTF8.GetBytes($env:OC_SECRET_IN); " +
        "[Convert]::ToBase64String([Security.Cryptography.ProtectedData]::Protect($b, $null, 'CurrentUser'))"
      : "Add-Type -AssemblyName System.Security; $b = [Convert]::FromBase64String($env:OC_SECRET_IN); " +
        "[Text.Encoding]::UTF8.GetString([Security.Cryptography.ProtectedData]::Unprotect($b, $null, 'CurrentUser'))"
  const result = spawnSync('powershell.exe', ['-NoProfile', '-NonInteractive', '-Command', script], {
    env: { ...process.env, OC_SECRET_IN: value, PSModulePath: '' },
    windowsHide: true,
    encoding: 'utf8'
  })
  const out = (result.stdout ?? '').trim()
  if (result.status !== 0 || !out) {
    throw new Error(
      mode === 'Unprotect'
        ? 'The database key cannot be decrypted – was the data folder copied from another Windows account or computer?'
        : `Windows DPAPI not available: ${(result.stderr ?? '').trim()}`
    )
  }
  return out
}
