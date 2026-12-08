import { contextBridge, ipcRenderer, type IpcRendererEvent } from 'electron'

export interface BootStatus {
  phase: 'setup' | 'backend' | 'ready' | 'error'
  message: string
  log: string[]
}

/**
 * Minimale Brücke zum Renderer: Startstatus, Neustart, Kiosk-Modus, Beenden.
 * Der Renderer bekommt keinen Zugriff auf Node.js.
 */
const api = {
  platform: process.platform,
  versions: {
    electron: process.versions.electron,
    chrome: process.versions.chrome
  },
  boot: {
    get: (): Promise<BootStatus> => ipcRenderer.invoke('boot:get'),
    retry: (): Promise<void> => ipcRenderer.invoke('boot:retry'),
    onStatus: (listener: (status: BootStatus) => void): (() => void) => {
      const handler = (_e: IpcRendererEvent, status: BootStatus) => listener(status)
      ipcRenderer.on('boot:status', handler)
      return () => ipcRenderer.removeListener('boot:status', handler)
    }
  },
  app: {
    restart: (): Promise<void> => ipcRenderer.invoke('app:restart'),
    getKiosk: (): Promise<boolean> => ipcRenderer.invoke('app:getKiosk'),
    setKiosk: (on: boolean): Promise<boolean> => ipcRenderer.invoke('app:setKiosk', on),
    getKeepAwake: (): Promise<boolean> => ipcRenderer.invoke('app:getKeepAwake'),
    setKeepAwake: (on: boolean): Promise<boolean> => ipcRenderer.invoke('app:setKeepAwake', on),
    quit: (): Promise<void> => ipcRenderer.invoke('app:quit')
  },
  web: {
    /** Nur Open-Meteo (Wetter-Werkzeug); der Hauptprozess prüft die Adresse. */
    fetch: (url: string): Promise<{ status: number; body: string | null; error: string | null }> =>
      ipcRenderer.invoke('web:fetch', url)
  }
}

contextBridge.exposeInMainWorld('officeCompanion', api)

export type OfficeCompanionApi = typeof api
