import { contextBridge, ipcRenderer, type IpcRendererEvent } from 'electron'

export interface BootStatus {
  phase: 'setup' | 'backend' | 'ready' | 'error'
  message: string
  log: string[]
}

/**
 * Minimale Brücke zum Renderer: Versionsinfo und Startstatus.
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
  }
}

contextBridge.exposeInMainWorld('officeCompanion', api)

export type OfficeCompanionApi = typeof api
