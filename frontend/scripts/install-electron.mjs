import { createHash } from 'node:crypto'
import { spawnSync } from 'node:child_process'
import { createRequire } from 'node:module'
import { createReadStream } from 'node:fs'
import { mkdtemp, readFile, rm, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const packageDir = resolve(dirname(fileURLToPath(import.meta.url)), '../node_modules/electron')
const electronPackage = JSON.parse(await readFile(join(packageDir, 'package.json'), 'utf8'))
const platform = process.env.ELECTRON_INSTALL_PLATFORM || process.env.npm_config_platform || process.platform
const arch = process.env.ELECTRON_INSTALL_ARCH || process.env.npm_config_arch || process.arch
const systemProxy = process.env.HTTPS_PROXY || process.env.https_proxy
const npmProxy = process.env.npm_config_https_proxy || process.env.npm_config_proxy

if (process.platform === 'win32' && platform === 'win32' && systemProxy && !new URL(systemProxy).username) {
  const filename = `electron-v${electronPackage.version}-${platform}-${arch}.zip`
  const checksumMap = JSON.parse(await readFile(join(packageDir, 'checksums.json'), 'utf8'))
  const expectedChecksum = checksumMap[filename]
  if (!expectedChecksum) throw new Error(`Missing Electron checksum for ${filename}.`)

  const proxyUrl = new URL(systemProxy)
  const downloadUrl = `https://github.com/electron/electron/releases/download/v${electronPackage.version}/${filename}`
  const downloadDir = await mkdtemp(join(tmpdir(), 'officecompanion-electron-'))
  const archive = join(downloadDir, filename)
  const curl = join(process.env.SystemRoot || 'C:\\Windows', 'System32', 'curl.exe')

  try {
    const result = spawnSync(curl, [
      '--fail', '--location', '--retry', '3', '--retry-delay', '2',
      '--ssl-revoke-best-effort', '--progress-bar',
      '--proxy', proxyUrl.origin, '--proxy-negotiate', '--proxy-user', ':',
      '-o', archive, downloadUrl
    ], { stdio: 'inherit' })

    if (result.error) throw result.error
    if (result.status !== 0) throw new Error(`Electron download failed (curl exit code ${result.status}).`)

    const hash = createHash('sha256')
    for await (const chunk of createReadStream(archive)) hash.update(chunk)
    const actualChecksum = hash.digest('hex')
    if (actualChecksum !== expectedChecksum) {
      throw new Error(`Electron checksum mismatch for ${filename}.`)
    }

    const dist = join(packageDir, 'dist')
    await rm(dist, { recursive: true, force: true })
    const require = createRequire(import.meta.url)
    const { extract } = require('@electron-internal/extract-zip')
    await extract(archive, { dir: dist })
    await writeFile(join(packageDir, 'path.txt'), 'electron.exe')
  } finally {
    await rm(downloadDir, { recursive: true, force: true })
  }
} else {
  if (npmProxy) {
    process.env.HTTPS_PROXY = npmProxy
    process.env.https_proxy = npmProxy
  }
  process.env.ELECTRON_GET_USE_PROXY = 'true'

  const result = spawnSync(process.execPath, ['node_modules/electron/install.js'], {
    stdio: 'inherit',
    env: process.env
  })

  if (result.error) throw result.error
  process.exitCode = result.status ?? 1
}
