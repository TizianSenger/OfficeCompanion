import { existsSync } from 'node:fs'
import { join, resolve } from 'node:path'
import { app } from 'electron'

/**
 * Wo was liegt – in der Entwicklung (start.bat / npm run dev) und in der installierten App.
 *
 *   Entwicklung:  <repo>/runtime/            Datenordner (Werkzeuge, Modelle, config.json)
 *                 <repo>/backend/target/*.jar  Backend (wenn OC_BACKEND_JAR gesetzt ist)
 *   Installiert:  %LOCALAPPDATA%\OfficeCompanion\   Datenordner
 *                 resources\backend\officecompanion.jar, resources\jre\, resources\scripts\
 */
export interface AppPaths {
  home: string
  backendJar: string | null
  java: string
  setupScript: string | null
  repoRoot: string | null
}

export function resolvePaths(): AppPaths {
  if (app.isPackaged) {
    const res = process.resourcesPath
    const javaExe = join(res, 'jre', 'bin', 'officecompanion-backend.exe')
    return {
      home: process.env['OC_HOME'] ?? join(app.getPath('home'), 'AppData', 'Local', 'OfficeCompanion'),
      backendJar: join(res, 'backend', 'officecompanion.jar'),
      java: existsSync(javaExe) ? javaExe : join(res, 'jre', 'bin', 'java.exe'),
      setupScript: join(res, 'scripts', 'setup.ps1'),
      repoRoot: null
    }
  }
  // out/main/index.js → <repo>/frontend/out/main
  const repoRoot = resolve(__dirname, '..', '..', '..')
  return {
    home: process.env['OC_HOME'] ?? join(repoRoot, 'runtime'),
    backendJar: process.env['OC_BACKEND_JAR'] ?? null,
    java: process.env['OC_JAVA'] ?? 'java',
    setupScript: process.env['OC_RUN_SETUP'] === '1' ? join(repoRoot, 'scripts', 'setup.ps1') : null,
    repoRoot
  }
}
